package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.product.support.ProductFixture;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.IllegalTransactionStateException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductServiceIntegrationTest extends ProductFixture {

    @Test
    @DisplayName("상품과 초기 재고 및 최초 이력을 함께 커밋한다")
    void createWithHistory() {
        productId = products.createProduct(userId, eventId, CREATE);

        tx.executeWithoutResult(status -> {
            assertThat(products.getProductDetail(productId)).isEqualTo(
                new ProductDetailResponse(productId, eventId, "빵", "설명", "img", 1200L, 3, 10));
            assertStock(10, 10, 0, 0, 0);
            assertThat(historyCount()).isOne();
            assertHistory("INIT:" + productId, null, 10, null, "AVAILABLE", "STOCK_INITIALIZED");
        });
    }

    @Test
    @DisplayName("부분 수정은 미지정 필드를 보존하고 증감분만 기록하며 동일 수량은 건너뛴다")
    void updateWithHistory() {
        productId = products.createProduct(userId, eventId, CREATE);
        var result = products.updateProduct(userId, productId, change("새 빵", 14));
        assertThat(result).isEqualTo(new ProductDetailResponse(productId, eventId, "새 빵", "설명", "img", 1200L, 3, 14));
        assertThat(products.getProductDetail(productId)).isEqualTo(result);
        assertStock(14, 14, 0, 0, 0);
        products.updateProduct(userId, productId, change(null, 14));
        assertThat(historyCount()).isEqualTo(2);
        products.updateProduct(userId, productId, change(null, 1));

        assertThat(products.getProductDetail(productId).availableStock()).isOne();
        assertThat(historyCount()).isEqualTo(3);
        assertAdjustments(14, 1);
    }

    @ParameterizedTest
    @CsvSource({"1,0,0", "0,1,0", "0,0,1"})
    @DisplayName("확보·확정·보류 재고가 있으면 초기 재고 변경과 선행 상품명 변경까지 롤백한다")
    void rejectAllocatedStock(int hold, int confirmed, int pending) {
        jdbc.update("""
            UPDATE inventories SET available_stock = 9, hold_stock = ?, confirmed_stock = ?, pending_stock = ?
            WHERE product_id = ?
            """, hold, confirmed, pending, productId);
        var before = products.getProductDetail(productId);

        var error = assertThrows(BusinessException.class,
            () -> products.updateProduct(userId, productId, change("변경", 20)));

        assertThat(error.getErrorCode()).isEqualTo(InventoryErrorCode.INVENTORY_UPDATE_FAILED);
        assertThat(products.getProductDetail(productId)).isEqualTo(before);
        assertStock(10, 9, hold, confirmed, pending);
        assertThat(historyCount()).isZero();
    }

    @Test
    @DisplayName("논리 삭제한 상품은 목록·상세·재삭제·공유 잠금에서 제외하고 재고와 이력을 보존한다")
    void softDelete() {
        long other = productId;
        productId = products.createProduct(userId, eventId, CREATE);

        products.deleteProduct(userId, productId);

        assertThat(deleted()).isTrue();
        assertThat(products.getProductsByEventId(eventId)).extracting(item -> item.productId()).containsExactly(other);
        assertThat(assertThrows(BusinessException.class, () -> products.getProductDetail(productId)).getErrorCode())
            .isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
        assertThat(assertThrows(BusinessException.class, () -> products.deleteProduct(userId, productId)).getErrorCode())
            .isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
        assertThat(assertThrows(BusinessException.class, () ->
            tx.executeWithoutResult(s -> products.getEventIdForShare(productId))).getErrorCode())
            .isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
        assertStock(10, 10, 0, 0, 0);
        assertThat(historyCount()).isOne();
        assertHistory("INIT:" + productId, null, 10, null, "AVAILABLE", "STOCK_INITIALIZED");
    }

    @Test
    @DisplayName("재고 초기값 변경과 상품 공유 잠금은 외부 트랜잭션이 필요하다")
    void requiresTransaction() {
        assertThrows(IllegalTransactionStateException.class, () -> inventory.updateInitialStock(productId, 2));
        assertThrows(IllegalTransactionStateException.class, () -> products.getEventIdForShare(productId));
        assertAdjustments();
    }

    @Test
    @DisplayName("이벤트 ID 조회는 상품 공유 잠금을 획득하고 다른 공유 조회만 커밋 전까지 허용한다")
    void sharedLock() throws SQLException {
        // 두 상품의 PK가 달라 상품 ID를 잘못 반환하는 SQL도 구분할 수 있다.
        long otherId = products.createProduct(userId, eventId, CREATE);
        tx.executeWithoutResult(status -> {
            assertThat(products.getEventIdForShare(otherId)).isEqualTo(eventId);
        });
        String query = "SELECT product_id FROM products WHERE product_id = ? FOR ";
        try (var connection = jdbc.getDataSource().getConnection();
             var reader = connection.prepareStatement(query + "SHARE NOWAIT")) {
            connection.setAutoCommit(false);
            reader.setLong(1, productId);
            assertExclusiveLock(() -> {
                assertThat(products.getEventIdForShare(productId)).isEqualTo(eventId);
                try (var rows = reader.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                    connection.rollback();
                } catch (SQLException e) {
                    throw new AssertionError(e);
                }
            }, query + "UPDATE NOWAIT", productId);
        }
    }

    @Test
    @DisplayName("재고만 수정해도 상품을 잠그고 상품명만 수정해도 재고를 커밋까지 잠근다")
    void locksBothRows() throws SQLException {
        assertExclusiveLock(() -> products.updateProduct(userId, productId, change(null, 11)),
            "SELECT product_id FROM products WHERE product_id = ? FOR SHARE NOWAIT", productId);
        assertExclusiveLock(() -> products.updateProduct(userId, productId, change("변경", null)),
            "SELECT product_id FROM inventories WHERE product_id = ? FOR SHARE NOWAIT", productId);
        assertAdjustments(11);
    }
}
