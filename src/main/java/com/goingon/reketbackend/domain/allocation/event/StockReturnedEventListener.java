package com.goingon.reketbackend.domain.allocation.event;

import com.goingon.reketbackend.domain.allocation.config.AllocationExecutorConfig;
import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 재고를 보류(pending)로 돌린 트랜잭션이 커밋되면 대기자에게 배정한다 (5.5.1).
 * <p>
 * 배정은 전용 실행기에서 새 트랜잭션으로 한다(#80). 이벤트를 발행한 요청(주문 취소, 배정 거절 등)은 배정을 기다리지 않고
 * 바로 끝나 첫 DB 연결을 돌려준다. 그래서 요청이 몰려도 "첫 연결을 쥔 채 두 번째 연결을 기다리는" 고갈이 생기지 않는다.
 * <p>
 * 같은 상품이 이미 큐에 있으면 다시 넣지 않는다. 배정은 실행 시점의 보류 재고를 모두 나눠 주므로 한 번이면 충분하다.
 * 배정이 시작되면 표시를 먼저 지워서, 실행 중에 새로 돌아온 재고는 다음 배정으로 이어진다.
 * <p>
 * 배정이 실패하거나 큐가 넘쳐도 예외를 밖으로 던지지 않는다. 보류 재고가 남아 있으면 PendingAllocationScheduler(1분)가 다시 배정한다.
 */
@Slf4j
@Component
public class StockReturnedEventListener {

    private final AllocationService allocationService;
    private final TransactionTemplate requiresNew;
    private final TaskExecutor allocationExecutor;
    private final Set<Long> queuedProductIds = ConcurrentHashMap.newKeySet();

    public StockReturnedEventListener(AllocationService allocationService,
                                      PlatformTransactionManager transactionManager,
                                      @Qualifier(AllocationExecutorConfig.ALLOCATION_EXECUTOR) TaskExecutor allocationExecutor) {
        this.allocationService = allocationService;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.allocationExecutor = allocationExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onStockReturned(StockReturnedEvent event) {
        Long productId = event.productId();
        if (!queuedProductIds.add(productId)) {
            return;   // 같은 상품 배정이 이미 기다리는 중
        }
        try {
            allocationExecutor.execute(() -> allocate(productId));
        } catch (TaskRejectedException e) {
            queuedProductIds.remove(productId);
            log.warn("배정 큐가 가득 차 건너뜀, 보완 스케줄러가 다시 시도한다. productId={}", productId);
        }
    }

    private void allocate(Long productId) {
        queuedProductIds.remove(productId);
        try {
            requiresNew.executeWithoutResult(status -> allocationService.allocate(productId));
        } catch (RuntimeException e) {
            log.warn("재고 반환 이벤트 배정 실패, 보완 스케줄러가 다시 시도한다. productId={}", productId, e);
        }
    }

    boolean isQueued(Long productId) {
        return queuedProductIds.contains(productId);
    }
}
