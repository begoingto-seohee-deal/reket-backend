package com.goingon.reketbackend.domain.quota.service;

import com.goingon.reketbackend.domain.inventory.support.ConcurrentRequests;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QuotaConcurrencyTest extends ConcurrentRequests {

    @Test
    @DisplayName("최초 대기 신청 100건이 동시에 들어와도 한도 행 한 건에 5개만 반영된다")
    void enforcePurchaseLimit() throws Exception {
        // Given
        stock(productId, 0, 0, 10, 0);
        assertThat(quotaCount()).isZero();

        // When
        var results = race(() -> {
            inventory.lockByProductId(productId);
            quota.lockOrCreate(productId, userId);
            quota.addWaiting(productId, userId, 1);
            return 1;
        });

        // Then
        assertThat(results.successes()).hasSize(5);
        assertThat(results.failures()).hasSize(95).containsOnly(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED);
        tx.executeWithoutResult(status -> {
            assertThat(quotaCount()).isOne();
            assertQuota(0, 0, 5);
            assertThat(quota.getRemainingQuantity(productId, userId)).isZero();
        });
    }
}
