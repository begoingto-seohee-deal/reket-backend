package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.ReleaseReason;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.IllegalTransactionStateException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Isolated
class InventoryServiceIntegrationTest extends InventoryQuotaFixture {

    @Test
    @DisplayName("재고 행이 없으면 선택 잠금은 빈 결과를 반환하고 필수 잠금은 재고 미존재 예외를 던진다")
    void missingInventoryContracts() {
        tx.executeWithoutResult(status -> assertThat(inventory.findAndLockByProductId(productId)).isEmpty());

        var error = assertThrows(BusinessException.class,
            () -> tx.executeWithoutResult(status -> inventory.lockByProductId(productId)));
        assertThat(error.getErrorCode()).isEqualTo(InventoryErrorCode.INVENTORY_NOT_FOUND);
    }

    @Test
    @DisplayName("선택 잠금은 재고 스냅샷을 반환하고 커밋까지 배타 잠금을 유지한다")
    void findAndLockUntilCommit() throws SQLException {
        stock(productId, 2, 0, 3, 5);

        assertExclusiveLock(() -> assertThat(inventory.findAndLockByProductId(productId))
                .contains(new InventoryService.StockSnapshot(2, 5)),
            "SELECT product_id FROM inventories WHERE product_id = ? FOR SHARE NOWAIT", productId);
        assertStock(10, 2, 0, 3, 5);
    }

    @Test
    @DisplayName("선택 잠금도 외부 트랜잭션 없이 호출할 수 없다")
    void findAndLockRequiresTransaction() {
        assertThrows(IllegalTransactionStateException.class, () -> inventory.findAndLockByProductId(productId));
    }

    @Test
    @DisplayName("재고 잠금 조회는 커밋까지 다른 연결의 공유 잠금을 차단한다")
    void lockInventoryUntilCommit() throws SQLException {
        stock(productId, 2, 0, 3, 5);

        assertExclusiveLock(() -> {
            var snapshot = inventory.lockByProductId(productId);
            assertThat(snapshot).isEqualTo(new InventoryService.StockSnapshot(2, 5));
        }, "SELECT product_id FROM inventories WHERE product_id = ? FOR SHARE NOWAIT", productId);

        assertStock(10, 2, 0, 3, 5);
    }

    @Test
    @DisplayName("초기 재고 100개를 전부 판매 가능으로 생성하고 최초 이력을 기록한다")
    void initializeStock() {
        tx.executeWithoutResult(status -> inventory.initializeStock(productId, 100));

        assertStock(100, 100, 0, 0, 0);
        assertThat(inventory.getAvailableStock(productId)).isEqualTo(100);
        assertThat(nextSequence()).isOne();
        assertThat(historyCount()).isOne();
        assertHistory("INIT:" + productId, null, 100, null, "AVAILABLE", "STOCK_INITIALIZED");
    }

    @ParameterizedTest
    @CsvSource({"REJECTED, ALLOCATION_REJECTED", "EXPIRED, ALLOCATION_EXPIRED"})
    @DisplayName("배정 확보와 사유별 반환 및 보류 해제 과정에서 재고와 이동 이력이 일치한다")
    void moveStockAndRecordHistory(ReleaseReason reason, String event) {
        // Given
        stock(productId, 2, 0, 3, 5);
        long allocationId = tx.execute(status -> allocation(3));
        assertStock(10, 2, 0, 3, 5);

        // When & Then
        locked(() -> inventory.holdPendingStock(productId, allocationId, 3));
        assertStock(10, 2, 3, 3, 2);
        assertHistory("ALLOC_HOLD:" + allocationId, allocationId, 3, "PENDING", "HOLD", "ALLOCATION_RESERVED");

        locked(() -> inventory.returnAllocationToPending(productId, allocationId, 3, reason));
        assertStock(10, 2, 0, 3, 5);
        assertHistory("ALLOC_RETURN:" + allocationId, allocationId, 3, "HOLD", "PENDING", event);

        String key = releaseKey();
        locked(() -> inventory.releasePendingStock(productId, 5, key));
        assertStock(10, 7, 0, 3, 0);
        assertHistory(key, null, 5, "PENDING", "AVAILABLE", "PENDING_RELEASED");
        assertThat(historyCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("보류 수량을 초과해 확보하면 재고와 이력이 변경되지 않는다")
    void insufficientPendingForHold() {
        stock(productId, 1, 2, 3, 4);
        long id = tx.execute(status -> allocation(5));
        assertRejected(InventoryErrorCode.INSUFFICIENT_PENDING_STOCK,
            () -> inventory.holdPendingStock(productId, id, 5));
    }

    @Test
    @DisplayName("임시 확보 수량을 초과해 반환하면 재고와 이력이 변경되지 않는다")
    void insufficientHoldForReturn() {
        stock(productId, 1, 2, 3, 4);
        long id = tx.execute(status -> allocation(3));
        assertRejected(InventoryErrorCode.INSUFFICIENT_HOLD_STOCK,
            () -> inventory.returnAllocationToPending(productId, id, 3, ReleaseReason.REJECTED));
    }

    @Test
    @DisplayName("보류 수량을 초과해 해제하면 재고와 이력이 변경되지 않는다")
    void insufficientPendingForRelease() {
        stock(productId, 1, 2, 3, 4);
        assertRejected(InventoryErrorCode.INSUFFICIENT_PENDING_STOCK,
            () -> inventory.releasePendingStock(productId, 5, releaseKey()));
    }

    private void assertRejected(InventoryErrorCode expected, Runnable move) {
        assertStock(10, 1, 2, 3, 4);
        BusinessException error = assertThrows(BusinessException.class, () -> locked(move));
        assertThat(error.getErrorCode()).isEqualTo(expected);
        assertStock(10, 1, 2, 3, 4);
        assertThat(historyCount()).isZero();
    }

    private void locked(Runnable move) {
        tx.executeWithoutResult(status -> {
            inventory.lockByProductId(productId);
            move.run();
        });
    }

    @Test
    @DisplayName("커서 다음의 보류 상품만 오름차순으로 중복이나 누락 없이 페이징한다")
    void pagePendingProducts() {
        // Given
        tx.executeWithoutResult(status -> {
            stock(productId, 0, 0, 0, 1);
            long first = createProduct();
            long empty = createProduct();
            long second = createProduct();
            long last = createProduct();
            stock(last, 0, 0, 0, 2);
            stock(empty, 3, 0, 0, 0);
            stock(second, 0, 0, 0, 1);
            stock(first, 0, 0, 0, 3);

            // When & Then
            var page = inventory.findPendingProductIds(productId, 2);
            assertThat(page).containsExactly(first, second);
            assertThat(inventory.findPendingProductIds(page.getLast(), 2)).containsExactly(last);
            assertThat(inventory.findPendingProductIds(last, 2)).isEmpty();
        });
    }
}
