package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.order.support.StockFlowFixture;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 재고가 돌아오는 순간의 동시 실행 (#124, WBS 8.6~8.8).
 * 모든 작업을 실제 서비스로 커밋하고, 끝난 뒤 재고·한도가 주문·배정·대기 기록과 맞는지 확인한다.
 *
 * <p>기한 경계 테스트는 기한 직전·직후에 사용자 요청을 흩어 보내고, 같은 시간에 스케줄러처럼 만료를 계속 시도한다.
 * 어느 쪽이 이기든 결과는 하나여야 하고 재고는 한 번만 움직여야 한다.
 */
class StockReturnConcurrencyTest extends StockFlowFixture {

    /** 기한 경계 테스트에서 기한을 지금부터 이만큼 뒤로 둔다 */
    private static final Duration DEADLINE_AFTER = Duration.ofMillis(400);
    /** 사용자 요청을 기한 앞뒤로 이 범위 안에서 흩는다 */
    private static final long JITTER_MILLIS = 40;

    // ---- 8.6 동시 주문 취소·중복 반환 ----

    @RepeatedTest(3)
    @DisplayName("8.6 같은 확정 주문을 동시에 8번 취소해도 재고·한도는 한 번만 돌아온다")
    void cancelConfirmedOrderOnce() throws Exception {
        stock(productId, 5, 0, 0, 0);
        long buyer = user();
        long orderId = order(buyer, item(productId, 2)).order().orderId();
        orderService.confirm(buyer, orderId);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> orderService.cancel(buyer, orderId) != null);
        }

        // 이미 취소된 주문을 다시 취소하면 같은 결과를 돌려준다
        assertThat(runTogether(tasks)).hasSize(8).containsOnly(true);
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(movements(productId, "ORDER_CANCELLED")).isOne();
        // 대기자가 없어 돌아온 2개는 다시 판매 가능 재고가 된다
        assertStock(5, 5, 0, 0, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(5)
    @DisplayName("8.6 미확정 주문의 취소와 만료가 기한 경계에서 겹쳐도 하나만 반영되고 재고는 한 번만 돌아온다")
    void cancelOrExpireAtDeadline() throws Exception {
        stock(productId, 5, 0, 0, 0);
        long buyer = user();
        long orderId = order(buyer, item(productId, 2)).order().orderId();
        LocalDateTime deadline = now().plus(DEADLINE_AFTER);
        setOrderDeadline(orderId, deadline);

        List<Boolean> results = runTogether(List.of(
            () -> nearDeadline(deadline, () -> orderService.cancel(buyer, orderId) != null),
            () -> expireUntilResolved(deadline, () -> orderService.expire(orderId), () -> orderStatus(orderId))));

        assertThat(results).as("[취소, 만료]").containsExactlyInAnyOrder(true, false);
        assertThat(orderStatus(orderId)).isEqualTo(results.getFirst() ? "CANCELLED" : "EXPIRED");
        assertThat(movements(productId, "ORDER_CANCELLED") + movements(productId, "ORDER_EXPIRED")).isOne();
        assertStock(5, 5, 0, 0, 0);
        assertConsistent(productId);
    }

    // ---- 8.7 신규 구매자·대기자 재고 선점 경쟁 ----

    @RepeatedTest(3)
    @DisplayName("8.7 품절 상품의 주문이 만료되는 순간 새 주문이 몰려도, 돌아온 재고는 기존 대기자가 받는다")
    void expiredStockGoesToWaiter() throws Exception {
        stock(productId, 2, 0, 0, 0);
        long buyer = user();
        long orderId = order(buyer, item(productId, 2)).order().orderId();
        long waiter = user();
        waiting(waiter, productId, 2, 1);
        setOrderDeadline(orderId, now().minusSeconds(1));

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> orderService.expire(orderId));
        for (int i = 0; i < 7; i++) {
            long newBuyer = user();
            tasks.add(() -> order(newBuyer, item(productId, 1)).created());
        }

        assertThat(runTogether(tasks)).containsExactly(true, false, false, false, false, false, false, false);
        assertThat(reservedAllocation(waiter, productId)).isPositive();
        assertStock(2, 0, 2, 0, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(3)
    @DisplayName("8.7 앞 대기자가 배정을 거절하는 순간 새 주문이 몰려도, 돌아온 재고는 다음 대기자가 받는다")
    void rejectedStockGoesToNextWaiter() throws Exception {
        stock(productId, 0, 0, 0, 2);
        long first = user();
        long allocationId = allocated(first, productId, 2);
        long next = user();
        waiting(next, productId, 2, 2);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> allocationService.reject(first, allocationId) != null);
        for (int i = 0; i < 7; i++) {
            long newBuyer = user();
            tasks.add(() -> order(newBuyer, item(productId, 1)).created());
        }

        assertThat(runTogether(tasks)).containsExactly(true, false, false, false, false, false, false, false);
        assertThat(allocationStatus(allocationId)).isEqualTo("REJECTED");
        assertThat(reservedAllocation(next, productId)).isPositive();
        assertStock(2, 0, 2, 0, 0);
        assertConsistent(productId);
    }

    // ---- 8.8 구매 확정·만료 동시 실행 ----

    @RepeatedTest(5)
    @DisplayName("8.8 주문 확정과 만료가 기한 경계에서 겹쳐도 확정·만료 중 하나만 반영되고 수량이 맞는다")
    void confirmOrExpireOrderAtDeadline() throws Exception {
        stock(productId, 5, 0, 0, 0);
        long buyer = user();
        long orderId = order(buyer, item(productId, 2)).order().orderId();
        LocalDateTime deadline = now().plus(DEADLINE_AFTER);
        setOrderDeadline(orderId, deadline);

        List<Boolean> results = runTogether(List.of(
            () -> nearDeadline(deadline, () -> orderService.confirm(buyer, orderId) != null),
            () -> expireUntilResolved(deadline, () -> orderService.expire(orderId), () -> orderStatus(orderId))));

        assertThat(results).as("[확정, 만료]").containsExactlyInAnyOrder(true, false);
        boolean confirmed = results.getFirst();
        assertThat(orderStatus(orderId)).isEqualTo(confirmed ? "CONFIRMED" : "EXPIRED");
        assertThat(movements(productId, "ORDER_CONFIRMED")).isEqualTo(confirmed ? 1 : 0);
        assertThat(movements(productId, "ORDER_EXPIRED")).isEqualTo(confirmed ? 0 : 1);
        assertStock(5, confirmed ? 3 : 5, 0, confirmed ? 2 : 0, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(5)
    @DisplayName("8.8 배정 확정과 만료가 기한 경계에서 겹쳐도 하나만 반영되고, 확정되면 주문이 한 건만 생긴다")
    void confirmOrExpireAllocationAtDeadline() throws Exception {
        stock(productId, 0, 0, 0, 2);
        long waiter = user();
        long allocationId = allocated(waiter, productId, 2);
        LocalDateTime deadline = now().plus(DEADLINE_AFTER);
        setAllocationDeadline(allocationId, deadline);

        List<Boolean> results = runTogether(List.of(
            () -> nearDeadline(deadline, () -> allocationService.confirm(waiter, allocationId).orderId() != null),
            () -> expireUntilResolved(deadline, () -> allocationService.expire(allocationId),
                () -> allocationStatus(allocationId))));

        assertThat(results).as("[확정, 만료]").containsExactlyInAnyOrder(true, false);
        boolean confirmed = results.getFirst();
        assertThat(allocationStatus(allocationId)).isEqualTo(confirmed ? "CONFIRMED" : "EXPIRED");
        assertThat(sum("SELECT COUNT(*) FROM orders WHERE user_id = ?", waiter)).isEqualTo(confirmed ? 1 : 0);
        // 배정 확정은 대기 주문을 확정하므로 재고 이력에 ORDER_CONFIRMED로 남는다
        assertThat(movements(productId, "ORDER_CONFIRMED")).isEqualTo(confirmed ? 1 : 0);
        assertThat(movements(productId, "ALLOCATION_EXPIRED")).isEqualTo(confirmed ? 0 : 1);
        // 만료되면 다음 대기자가 없어 판매 가능 재고로 풀린다
        assertStock(2, confirmed ? 0 : 2, 0, confirmed ? 2 : 0, 0);
        assertConsistent(productId);
    }

    // ---- 실행 도구 ----

    /** 사용자 요청: 기한 앞뒤로 흩어진 시각에 한 번 보낸다. 거절되면(기한 지남 등) false */
    private Boolean nearDeadline(LocalDateTime deadline, Callable<Boolean> userAction) throws Exception {
        long jitter = ThreadLocalRandom.current().nextLong(-JITTER_MILLIS, JITTER_MILLIS + 1);
        sleepUntil(deadline.plus(Duration.ofMillis(jitter)));
        try {
            return userAction.call();
        } catch (BusinessException e) {
            return false;
        }
    }

    /**
     * 스케줄러 역할: 기한이 지날 때까지 만료를 계속 시도한다. 만료했으면 true,
     * 그 전에 사용자 요청이 먼저 처리돼 더 이상 RESERVED가 아니면 false.
     */
    private Boolean expireUntilResolved(LocalDateTime deadline, Callable<Boolean> expire, Callable<String> status)
        throws Exception {
        LocalDateTime giveUpAt = deadline.plusSeconds(5);
        while (now().isBefore(giveUpAt)) {
            if (expire.call()) {
                return true;
            }
            if (!"RESERVED".equals(status.call())) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        throw new AssertionError("기한이 지나고 5초가 넘도록 만료도 확정도 되지 않았습니다.");
    }

    private void sleepUntil(LocalDateTime time) {
        while (now().isBefore(time)) {
            LockSupport.parkNanos(Duration.between(now(), time).toNanos());
        }
    }

    /** 모든 작업을 시작선에 세운 뒤 한꺼번에 출발시킨다. 예외나 20초 초과(교착 의심)는 그대로 실패로 드러난다. */
    private static List<Boolean> runTogether(List<Callable<Boolean>> tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(tasks.size())) {
            List<Future<Boolean>> futures = tasks.stream().map(task -> pool.submit(() -> {
                ready.countDown();
                start.await();
                return task.call();
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
