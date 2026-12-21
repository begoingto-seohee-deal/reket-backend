package com.goingon.reketbackend.domain.quota.service;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.mapper.QuotaMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QuotaServiceIntegrationTest extends InventoryQuotaFixture {

    @BeforeEach
    void prepareInventory() {
        stock(productId, 0, 1, 9, 0);
    }

    @Test
    @DisplayName("한도 행이 없는 사용자는 상품의 구매 한도 전체를 사용할 수 있다")
    void remainingWithoutQuota() {
        assertThat(quotaCount()).isZero();
        assertThat(quota.getRemainingQuantity(productId, userId)).isEqualTo(5);
    }

    @ParameterizedTest
    @CsvSource({"2, 1, 1, 1", "2, 1, 2, 0"})
    @DisplayName("확정, 임시 확보, 대기 수량을 모두 차감해 잔여 한도를 계산한다")
    void remainingWithQuota(int confirmed, int held, int waiting, int remaining) {
        seedQuota(confirmed, held, waiting);
        assertThat(quota.getRemainingQuantity(productId, userId)).isEqualTo(remaining);
        assertQuota(confirmed, held, waiting);
    }

    @Test
    @DisplayName("존재하지 않는 상품은 한도를 조회할 수 없다")
    void missingProduct() {
        assertProductNotFound(-productId);
    }

    @Test
    @DisplayName("삭제 상품은 한도를 조회할 수 없다")
    void deletedProduct() {
        deleteProduct();
        assertProductNotFound(productId);
    }

    private void deleteProduct() {
        assertThat(jdbc.update("UPDATE products SET is_deleted = TRUE WHERE product_id = ?", productId)).isOne();
    }

    private void assertProductNotFound(long id) {
        BusinessException ex = assertThrows(BusinessException.class, () -> quota.getRemainingQuantity(id, userId));
        assertThat(ex.getErrorCode()).isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    @DisplayName("최초 잠금 요청은 모든 수량이 0인 한도 행 하나를 만든다")
    void createQuota() {
        assertThat(quotaCount()).isZero();
        withQuotaLock(() -> assertQuota(0, 0, 0));
        assertQuota(0, 0, 0);
    }

    @Test
    @DisplayName("기존 한도 행의 수량을 보존하고 커밋 전까지 다른 연결의 공유 잠금을 차단한다")
    void preserveAndExclusivelyLockExistingQuota() throws SQLException {
        // Given
        seedQuota(2, 1, 1);
        assertExclusiveLock(() -> {
            inventory.lockByProductId(productId);
            quota.lockOrCreate(productId, userId);
        }, """
            SELECT waiting_quantity FROM user_product_quotas
            WHERE user_id = ? AND product_id = ? FOR SHARE NOWAIT
            """, userId, productId);
        assertQuota(2, 1, 1);
        assertThat(quotaCount()).isOne();
    }

    @Test
    @DisplayName("구매 한도까지 대기를 늘리고 초과 요청만 거절한다")
    void addWaitingUpToLimit() {
        seedQuota(2, 1, 0);

        withQuotaLock(() -> quota.addWaiting(productId, userId, 1));
        assertQuota(2, 1, 1);
        withQuotaLock(() -> quota.addWaiting(productId, userId, 1));
        assertQuota(2, 1, 2);

        assertRejected(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED, () -> quota.addWaiting(productId, userId, 1));
        assertQuota(2, 1, 2);
    }

    @Test
    @DisplayName("삭제 상품은 한도가 남아도 상품 미존재로 거절하고 수량을 유지한다")
    void rejectWaitingOnDeletedProduct() {
        seedQuota(1, 1, 1);
        deleteProduct();
        assertQuota(1, 1, 1);

        assertRejected(ProductErrorCode.PRODUCT_NOT_FOUND, () -> quota.addWaiting(productId, userId, 1));
        assertQuota(1, 1, 1);
    }

    @Test
    @DisplayName("상품 행 자체가 없는 경우 대기 증가 실패를 한도 초과로 처리하지 않는다")
    void rejectWaitingOnMissingProduct() {
        // 존재하지 않는 상품은 FK상 한도 행도 만들 수 없어 증가 메서드의 실패 분기만 호출한다.
        BusinessException error = assertThrows(BusinessException.class, () ->
            tx.executeWithoutResult(status -> quota.addWaiting(-productId, userId, 1)));

        assertThat(error.getErrorCode()).isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
    }

    @Test
    @DisplayName("활성 상품 조회는 공유 잠금을 허용하고 커밋까지 다른 연결의 배타적 잠금을 막는다")
    void activeProductReadHoldsSharedLock(@Autowired QuotaMapper mapper) throws SQLException {
        // Given: 다른 UPDATE의 잠금이 섞이지 않도록 조회만 실행한다.
        try (Connection other = jdbc.getDataSource().getConnection()) {
            other.setAutoCommit(false);

            // When
            tx.executeWithoutResult(status -> {
                assertThat(mapper.findActiveProductId(productId)).contains(productId);
                SQLException blocked = assertThrows(SQLException.class, () -> probeProduct(other, true));
                assertThat(blocked.getErrorCode()).isEqualTo(3572);
                assertDoesNotThrow(() -> probeProduct(other, false));
            });

            // Then: 두 번째 연결의 공유 잠금을 제거한 뒤 배타적 잠금을 다시 시도한다.
            other.rollback();
            probeProduct(other, true);
            other.rollback();
        }
    }

    private void probeProduct(Connection connection, boolean exclusive) throws SQLException {
        String sql = "SELECT product_id FROM products WHERE product_id = ? "
            + (exclusive ? "FOR UPDATE NOWAIT" : "FOR SHARE NOWAIT");
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, productId);
            try (var rows = statement.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong(1)).isEqualTo(productId);
            }
        }
    }

    @Test
    @DisplayName("반복 읽기 스냅샷이 있어도 대기 증가 실패 시 다른 트랜잭션이 커밋한 삭제를 확인한다")
    void detectCommittedDeletionAfterSnapshot() {
        // Given
        seedQuota(1, 1, 1);
        var reader = new TransactionTemplate(tx.getTransactionManager());
        reader.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var writer = new TransactionTemplate(tx.getTransactionManager());
        writer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        // When
        BusinessException error = assertThrows(BusinessException.class, () -> reader.executeWithoutResult(status -> {
            assertThat(isDeleted()).isFalse();
            writer.executeWithoutResult(inner -> deleteProduct());
            // 일반 SELECT는 여전히 삭제 전 스냅샷을 본다.
            assertThat(isDeleted()).isFalse();
            inventory.lockByProductId(productId);
            quota.lockOrCreate(productId, userId);
            quota.addWaiting(productId, userId, 1);
        }));

        // Then
        assertThat(error.getErrorCode()).isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
        tx.executeWithoutResult(status -> {
            assertThat(isDeleted()).isTrue();
            assertQuota(1, 1, 1);
        });
    }

    private boolean isDeleted() {
        return jdbc.queryForObject("SELECT is_deleted FROM products WHERE product_id = ?", Boolean.class, productId);
    }

    @Test
    @DisplayName("대기 수량을 부분 또는 전량 차감할 수 있고 초과 차감은 거절한다")
    void releaseWaiting() {
        seedQuota(1, 1, 3);
        IntConsumer release = n -> quota.releaseWaiting(productId, userId, n);

        withQuotaLock(() -> release.accept(1));
        assertQuota(1, 1, 2);
        assertRejected(QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY, () -> release.accept(3));
        assertQuota(1, 1, 2);
        withQuotaLock(() -> release.accept(2));
        assertQuota(1, 1, 0);
    }

    @Test
    @DisplayName("대기 수량만큼만 임시 확보로 옮기고 두 수량의 합을 보존한다")
    void moveWaitingToHeld() {
        seedQuota(1, 1, 3);
        IntConsumer move = n -> quota.moveWaitingToHeld(productId, userId, n);

        withQuotaLock(() -> move.accept(1));
        assertQuota(1, 2, 2);
        assertRejected(QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY, () -> move.accept(3));
        assertQuota(1, 2, 2);
        withQuotaLock(() -> move.accept(2));
        assertQuota(1, 4, 0);
    }

    @Test
    @DisplayName("임시 확보 수량을 부분 또는 전량 해제할 수 있고 초과 해제는 거절한다")
    void releaseHeld() {
        seedQuota(1, 3, 1);
        IntConsumer release = n -> quota.releaseHeld(productId, userId, n);

        withQuotaLock(() -> release.accept(1));
        assertQuota(1, 2, 1);
        assertRejected(QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY, () -> release.accept(3));
        assertQuota(1, 2, 1);
        withQuotaLock(() -> release.accept(2));
        assertQuota(1, 0, 1);
    }

    private void assertRejected(ErrorCode expected, Runnable action) {
        BusinessException error = assertThrows(BusinessException.class, () -> withQuotaLock(action));
        assertThat(error.getErrorCode()).isEqualTo(expected);
    }
}
