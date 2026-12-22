package com.goingon.reketbackend.domain.allocation.scheduler;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 구매 확정 기한(3시간)이 지난 배정을 만료한다. (5.5.11, POL-ALC-014)
 * <p>
 * - 조건(RESERVED, expires_at <= now)으로 찾으므로 서버가 재시작돼도 밀린 만료를 다음 실행에서 처리한다. (NFR-011)
 * - 배정마다 독립 트랜잭션. 확정과 동시에 오면 재고 잠금으로 직렬화되어 하나만 성공한다.
 * - 만료로 돌아온 재고는 커밋 후 재고 반환 이벤트로 다음 대기자에게 재배정된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AllocationExpiryScheduler {

    static final int BATCH_SIZE = 100;

    private final AllocationService allocationService;

    @Scheduled(fixedDelayString = "${reket.allocation.expire-delay:PT1M}",
            initialDelayString = "${reket.allocation.expire-delay:PT1M}")
    public void expireAllocations() {
        long afterAllocationId = 0;
        while (true) {
            List<Long> allocationIds = allocationService.findExpiredAllocationIds(afterAllocationId, BATCH_SIZE);
            for (Long allocationId : allocationIds) {
                try {
                    allocationService.expire(allocationId);
                } catch (RuntimeException e) {
                    log.error("배정 만료 실패 allocationId={}", allocationId, e);
                }
            }
            if (allocationIds.size() < BATCH_SIZE) {
                return;
            }
            afterAllocationId = allocationIds.getLast();
        }
    }
}
