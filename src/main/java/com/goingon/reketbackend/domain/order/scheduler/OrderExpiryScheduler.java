package com.goingon.reketbackend.domain.order.scheduler;

import com.goingon.reketbackend.domain.order.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 임시 확보 시간(10분)이 지난 미확정 주문을 만료하고 재고·한도를 돌려준다. (5.3.10, #51)
 * <p>
 * - 조건(RESERVED, expires_at <= now)으로 찾으므로 서버가 재시작돼도 밀린 만료를 다음 실행에서 처리한다. (NFR-011)
 * - 주문마다 독립 트랜잭션. 한 주문이 실패해도 나머지는 계속 처리하고, 실패한 주문은 다음 실행에서 다시 시도한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderExpiryScheduler {

    static final int BATCH_SIZE = 100;

    private final OrderService orderService;

    @Scheduled(fixedDelayString = "${reket.order.expire-delay:PT1M}",
        initialDelayString = "${reket.order.expire-delay:PT1M}")
    public void expireOrders() {
        long afterOrderId = 0;
        while (true) {
            List<Long> orderIds = orderService.findExpiredOrderIds(afterOrderId, BATCH_SIZE);
            for (Long orderId : orderIds) {
                try {
                    orderService.expire(orderId);
                } catch (RuntimeException e) {
                    log.error("주문 만료 실패 orderId={}", orderId, e);
                }
            }
            if (orderIds.size() < BATCH_SIZE) {
                return;
            }
            afterOrderId = orderIds.getLast();
        }
    }
}
