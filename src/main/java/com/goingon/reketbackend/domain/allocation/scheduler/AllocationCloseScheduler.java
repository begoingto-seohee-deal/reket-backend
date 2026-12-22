package com.goingon.reketbackend.domain.allocation.scheduler;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 재배정 마감 시각이 지난 상품을 마감 처리한다. (5.5.17, POL-END-006~009)
 * <p>
 * - 미배정 대기가 남은 상품만 찾고, 처리 후에는 조건에서 빠지므로 다시 실행해도 같은 결과다. (조건 기반 멱등)
 * - 보류 재고만 남은 상품은 보완 배정 스케줄러가 배정을 시도할 때 마감을 확인해 같은 처리를 한다.
 * - 상품마다 독립 트랜잭션.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AllocationCloseScheduler {

    static final int BATCH_SIZE = 100;

    private final AllocationService allocationService;

    @Scheduled(fixedDelayString = "${reket.allocation.close-delay:PT1M}",
            initialDelayString = "${reket.allocation.close-delay:PT1M}")
    public void closeExpiredProducts() {
        long afterProductId = 0;
        while (true) {
            List<Long> productIds = allocationService.findClosableProductIds(afterProductId, BATCH_SIZE);
            for (Long productId : productIds) {
                try {
                    allocationService.close(productId);
                } catch (RuntimeException e) {
                    log.error("재배정 마감 처리 실패 productId={}", productId, e);
                }
            }
            if (productIds.size() < BATCH_SIZE) {
                return;
            }
            afterProductId = productIds.getLast();
        }
    }
}
