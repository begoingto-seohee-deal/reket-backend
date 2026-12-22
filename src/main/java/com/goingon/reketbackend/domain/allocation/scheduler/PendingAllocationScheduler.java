package com.goingon.reketbackend.domain.allocation.scheduler;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 보류 재고(pending)가 남은 상품을 주기적으로 찾아 배정한다. (5.5.1 보완, 5.5.8)
 * <p>
 * - 이벤트 유실·리스너 실패, 기존 배정이 처리되어 보류가 풀린 경우를 메운다.
 * - 상품마다 독립 트랜잭션이라 한 상품의 실패가 다른 상품을 막지 않는다.
 * - 서버 여러 대·중복 실행이어도 상품별 재고 잠금으로 직렬화되고, 실행마다 잠금 후 현재 수량을 다시 계산한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingAllocationScheduler {

    static final int BATCH_SIZE = 100;

    private final InventoryService inventoryService;
    private final AllocationService allocationService;

    @Scheduled(fixedDelayString = "${reket.allocation.retry-delay:PT1M}",
            initialDelayString = "${reket.allocation.retry-delay:PT1M}")
    public void allocatePendingStock() {
        long afterProductId = 0;
        while (true) {
            List<Long> productIds = inventoryService.findPendingProductIds(afterProductId, BATCH_SIZE);
            for (Long productId : productIds) {
                try {
                    allocationService.allocate(productId);
                } catch (RuntimeException e) {
                    log.error("보류 재고 배정 실패 productId={}", productId, e);
                }
            }
            if (productIds.size() < BATCH_SIZE) {
                return;
            }
            afterProductId = productIds.getLast();
        }
    }
}
