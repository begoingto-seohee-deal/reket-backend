package com.goingon.reketbackend.domain.allocation.event;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문 취소·만료, 배정 거절·만료로 재고가 보류 상태(pending)로 돌아오면 배정을 시도한다. (5.5.1, POL-ALC-001)
 * <p>
 * - 재고를 옮긴 트랜잭션이 커밋된 뒤(AFTER_COMMIT) 새 트랜잭션에서 배정한다.
 *   AFTER_COMMIT 단계에서 일반 @Transactional(REQUIRED)은 이미 끝난 트랜잭션에 참여하므로 REQUIRES_NEW로 연다.
 * - 배정이 실패해도 예외를 밖으로 던지지 않는다. 이미 커밋된 주문 취소 요청이 실패로 응답되면 안 되기 때문이다.
 *   이벤트는 메모리 전달이라 유실될 수도 있으므로, 실패·유실분은 {@code PendingAllocationScheduler}가 메운다.
 */
@Slf4j
@Component
public class StockReturnedEventListener {

    private final AllocationService allocationService;
    private final TransactionTemplate requiresNew;

    public StockReturnedEventListener(AllocationService allocationService,
                                      PlatformTransactionManager transactionManager) {
        this.allocationService = allocationService;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStockReturned(StockReturnedEvent event) {
        try {
            requiresNew.executeWithoutResult(status -> allocationService.allocate(event.productId()));
        } catch (RuntimeException e) {
            log.warn("재고 반환 이벤트 배정 실패, 보완 스케줄러가 다시 시도한다. productId={}", event.productId(), e);
        }
    }
}
