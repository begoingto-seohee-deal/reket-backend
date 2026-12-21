package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.support.ConcurrentRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class InventoryConcurrencyTest extends ConcurrentRequests {

    @Test
    @DisplayName("같은 상품의 대기 순번을 동시에 발급해도 1부터 100까지 한 번씩만 발급한다")
    void issueUniqueSequences() throws Exception {
        // Given
        stock(productId, 0, 0, 0, 10);
        assertThat(nextSequence()).isOne();

        // When
        var results = race(() -> inventory.issueWaitlistSequence(productId));

        // Then
        assertThat(results.failures()).isEmpty();
        assertThat(results.successes()).containsExactlyInAnyOrderElementsOf(
            LongStream.rangeClosed(1, 100).boxed().toList());
        tx.executeWithoutResult(status -> {
            assertThat(nextSequence()).isEqualTo(101);
            assertStock(10, 0, 0, 0, 10);
        });
    }

    @Test
    @DisplayName("보류 재고 10개에 동시 해제 요청 100건이 들어와도 10개만 전환된다")
    void releaseOnlyExistingStock() throws Exception {
        // Given
        stock(productId, 0, 0, 0, 10);
        assertStock(10, 0, 0, 0, 10);

        // When
        var results = race(() -> {
            String key = releaseKey();
            inventory.lockByProductId(productId);
            inventory.releasePendingStock(productId, 1, key);
            return key;
        });

        // Then
        assertThat(results.successes()).hasSize(10).doesNotHaveDuplicates();
        assertThat(results.failures()).hasSize(90).containsOnly(InventoryErrorCode.INSUFFICIENT_PENDING_STOCK);
        tx.executeWithoutResult(status -> {
            assertStock(10, 10, 0, 0, 0);
            assertThat(historyCount()).isEqualTo(10);
            results.successes().forEach(key ->
                assertHistory(key, null, 1, "PENDING", "AVAILABLE", "PENDING_RELEASED"));
        });
    }
}
