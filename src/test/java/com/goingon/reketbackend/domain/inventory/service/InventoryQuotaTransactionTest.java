package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.service.InventoryService.ReleaseReason;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.IllegalTransactionStateException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InventoryQuotaTransactionTest extends InventoryQuotaFixture {

    @Test
    @DisplayName("외부 트랜잭션 없이 재고 잠금 및 변경을 요청하면 서비스 프록시가 거절한다")
    void inventoryRequiresTransaction() {
        long allocationId = tx.execute(status -> allocation(1));
        assertAll(
            () -> assertThrows(IllegalTransactionStateException.class, () -> inventory.initializeStock(productId, 1)),
            () -> assertThrows(IllegalTransactionStateException.class, () -> inventory.lockByProductId(productId)),
            () -> assertThrows(IllegalTransactionStateException.class, () -> inventory.issueWaitlistSequence(productId)),
            () -> assertThrows(IllegalTransactionStateException.class,
                () -> inventory.holdPendingStock(productId, allocationId, 1)),
            () -> assertThrows(IllegalTransactionStateException.class,
                () -> inventory.returnAllocationToPending(productId, allocationId, 1, ReleaseReason.REJECTED)),
            () -> assertThrows(IllegalTransactionStateException.class,
                () -> inventory.releasePendingStock(productId, 1, releaseKey()))
        );
    }

    @Test
    @DisplayName("외부 트랜잭션 없이 한도 잠금 및 변경을 요청하면 서비스 프록시가 거절한다")
    void quotaRequiresTransaction() {
        assertAll(
            () -> assertThrows(IllegalTransactionStateException.class, () -> quota.lockOrCreate(productId, userId)),
            () -> assertThrows(IllegalTransactionStateException.class, () -> quota.addWaiting(productId, userId, 1)),
            () -> assertThrows(IllegalTransactionStateException.class, () -> quota.releaseWaiting(productId, userId, 1)),
            () -> assertThrows(IllegalTransactionStateException.class,
                () -> quota.moveWaitingToHeld(productId, userId, 1)),
            () -> assertThrows(IllegalTransactionStateException.class, () -> quota.releaseHeld(productId, userId, 1))
        );
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("상위 작업 실패 시 재고와 이력이 복구되고 신규 한도 행 또는 기존 행 변경이 롤백된다")
    void rollbackAfterSuccessfulWrites(boolean existingQuota) {
        // Given
        stock(productId, 2, 0, 3, 5);
        if (existingQuota) {
            seedQuota(1, 1, 1);
        }
        int initial = existingQuota ? 1 : 0;
        String key = releaseKey();
        RuntimeException failure = new RuntimeException("상위 작업 실패");

        // When
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> withQuotaLock(() -> {
            quota.addWaiting(productId, userId, 2);
            inventory.releasePendingStock(productId, 2, key);
            assertQuota(initial, initial, initial + 2);
            assertStock(10, 4, 0, 3, 3);
            assertHistory(key, null, 2, "PENDING", "AVAILABLE", "PENDING_RELEASED");
            throw failure;
        }));

        // Then
        assertThat(thrown).isSameAs(failure);
        tx.executeWithoutResult(status -> {
            assertStock(10, 2, 0, 3, 5);
            assertThat(historyCount()).isZero();
            if (existingQuota) {
                assertQuota(1, 1, 1);
            } else {
                assertThat(quotaCount()).isZero();
            }
        });
    }

    @Test
    @DisplayName("동일 이동 키로 다시 해제하면 MySQL 고유 제약으로 두 번째 재고 변경만 롤백된다")
    void duplicateMovementRollsBackSecondUpdate() {
        // Given
        stock(productId, 0, 0, 0, 10);
        String key = releaseKey();
        Runnable release = () -> tx.executeWithoutResult(status -> {
            inventory.lockByProductId(productId);
            inventory.releasePendingStock(productId, 3, key);
        });
        release.run();
        assertStock(10, 3, 0, 0, 7);

        // When
        DuplicateKeyException duplicate = assertThrows(DuplicateKeyException.class, release::run);

        // Then
        assertThat(duplicate.getMostSpecificCause()).isInstanceOfSatisfying(SQLException.class, sql -> {
            assertThat(sql.getErrorCode()).isEqualTo(1062);
            assertThat(sql.getMessage()).contains("uk_histories_movement");
        });
        tx.executeWithoutResult(status -> {
            assertStock(10, 3, 0, 0, 7);
            assertThat(historyCount()).isOne();
            assertHistory(key, null, 3, "PENDING", "AVAILABLE", "PENDING_RELEASED");
        });
    }
}
