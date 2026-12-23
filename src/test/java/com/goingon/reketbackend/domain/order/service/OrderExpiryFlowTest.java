package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.exception.OrderErrorCode;
import com.goingon.reketbackend.domain.order.mapper.OrderMapper;
import com.goingon.reketbackend.domain.order.scheduler.OrderExpiryScheduler;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 DB에 커밋하며 주문 만료 → 재고·한도 반환 → 대기 배정까지 확인한다.
 */
class OrderExpiryFlowTest extends InventoryQuotaFixture {

    @Autowired
    private OrderService orderService;
    @Autowired
    private OrderExpiryScheduler scheduler;
    @Autowired
    private OrderMapper orderMapper;
    @Autowired
    private Clock clock;

    @BeforeEach
    void openSale() {
        LocalDateTime now = now();
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
        stock(productId, 10, 0, 0, 0);
    }

    // 상위 클래스 정리보다 먼저 실행된다: 주문을 참조하는 이력부터 지운다.
    @AfterEach
    void removeOrders() {
        jdbc.update("""
            DELETE h FROM inventory_histories h JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("""
            DELETE i FROM order_items i JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
        jdbc.update("""
            DELETE q FROM user_product_quotas q JOIN products p USING (product_id) WHERE p.event_id = ?""", eventId);
    }

    @Test
    @DisplayName("다중 상품 주문을 만료하면 실제 확보 수량만큼 재고와 한도를 돌려주고, 대기자가 없으면 판매 가능 재고가 된다")
    void expiresAllItems() {
        long second = createProduct();
        stock(second, 1, 0, 0, 0);
        // 두 번째 상품은 3개를 요청하지만 재고가 1개라 1개만 확보된다
        long orderId = order(new OrderItemRequest(productId, 2), new OrderItemRequest(second, 3));
        assertStock(10, 8, 2, 0, 0);
        // 판매가 끝난 뒤에도 만료는 처리된다
        jdbc.update("UPDATE sale_events SET end_at = ? WHERE event_id = ?", now().minusSeconds(1), eventId);
        passDeadline(orderId);

        assertThat(orderService.expire(orderId)).isTrue();

        assertThat(status(orderId)).isEqualTo("EXPIRED");
        assertStock(10, 10, 0, 0, 0);
        assertQuota(0, 0, 0);
        assertThat(jdbc.queryForObject("SELECT available_stock FROM inventories WHERE product_id = ?",
            Integer.class, second)).isOne();
        assertThat(jdbc.queryForList("""
            SELECT h.quantity FROM inventory_histories h
            JOIN order_items i ON h.movement_key = CONCAT('ORDER_EXPIRE:', i.order_item_id)
            WHERE i.order_id = ? AND h.from_state = 'HOLD' AND h.to_state = 'PENDING' AND h.event_type = 'ORDER_EXPIRED'
            ORDER BY i.product_id""", Integer.class, orderId)).containsExactly(2, 1);
    }

    @Test
    @DisplayName("스케줄러가 만료한 재고는 기존 대기자에게 먼저 배정된다")
    void returnedStockGoesToWaiter() {
        long orderId = order(new OrderItemRequest(productId, 2));
        // 남은 재고 8개는 다른 구매자가 확정했고, 대기 1건(2개)이 기다리는 상황
        jdbc.update("UPDATE inventories SET available_stock = 0, confirmed_stock = 8 WHERE product_id = ?", productId);
        jdbc.update("UPDATE user_product_quotas SET waiting_quantity = 2 WHERE product_id = ?", productId);
        jdbc.update("""
            INSERT INTO waitlists(user_id, product_id, queue_sequence, requested_quantity, remaining_quantity,
                                  idempotency_key) VALUES (?, ?, 1, 2, 2, ?)
            """, userId, productId, UUID.randomUUID().toString());
        passDeadline(orderId);

        scheduler.expireOrders();

        assertThat(status(orderId)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForList("""
            SELECT a.quantity FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
            WHERE w.product_id = ? AND a.status = 'RESERVED'""", Integer.class, productId)).containsExactly(2);
        assertStock(10, 0, 2, 8, 0);
        assertQuota(0, 2, 0);
    }

    @Test
    @DisplayName("만료 시각 정각부터 대상이고, 1µs 전이거나 이미 끝난 주문은 대상이 아니다")
    void findsFromExactDeadline() {
        long orderId = order(new OrderItemRequest(productId, 1));
        LocalDateTime expiresAt = jdbc.queryForObject(
            "SELECT expires_at FROM orders WHERE order_id = ?", LocalDateTime.class, orderId);

        assertThat(orderMapper.findExpiredIds(expiresAt, 0, 100)).contains(orderId);
        assertThat(orderMapper.findExpiredIds(expiresAt.minusNanos(1_000), 0, 100)).doesNotContain(orderId);
        assertThat(orderMapper.findExpiredIds(expiresAt, orderId, 100)).doesNotContain(orderId);

        orderService.confirm(userId, orderId);
        assertThat(orderMapper.findExpiredIds(expiresAt, 0, 100)).doesNotContain(orderId);
    }

    @Test
    @DisplayName("만료 전이거나 확정된 주문, 없는 주문은 바꾸지 않는다")
    void ignoresNotExpirable() {
        long orderId = order(new OrderItemRequest(productId, 2));
        assertThat(orderService.expire(orderId)).isFalse();
        assertStock(10, 8, 2, 0, 0);

        orderService.confirm(userId, orderId);
        passDeadline(orderId);
        assertThat(orderService.expire(orderId)).isFalse();
        assertThat(status(orderId)).isEqualTo("CONFIRMED");
        assertStock(10, 8, 0, 2, 0);

        assertThat(orderService.expire(Long.MAX_VALUE)).isFalse();
    }

    @Test
    @DisplayName("한 상품의 반환이 실패하면 주문·재고·한도·이력을 모두 되돌린다")
    void rollsBackTogether() {
        long second = createProduct();
        stock(second, 5, 0, 0, 0);
        long orderId = order(new OrderItemRequest(productId, 2), new OrderItemRequest(second, 1));
        // 두 번째 상품의 한도 기록이 어긋나 첫 번째 상품을 처리한 뒤 실패하는 상황
        jdbc.update("UPDATE user_product_quotas SET held_quantity = 0 WHERE product_id = ?", second);
        passDeadline(orderId);

        assertThatThrownBy(() -> orderService.expire(orderId)).isInstanceOf(BusinessException.class);

        assertThat(status(orderId)).isEqualTo("RESERVED");
        assertStock(10, 8, 2, 0, 0);
        assertQuota(0, 2, 0);
        assertThat(movements("ORDER_EXPIRED")).isZero();
    }

    @Test
    @DisplayName("같은 주문을 동시에 8번 만료해도 한 번만 반환한다")
    void expiresOnce() throws Exception {
        long orderId = order(new OrderItemRequest(productId, 2));
        passDeadline(orderId);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tasks.add(() -> orderService.expire(orderId));
        }

        assertThat(runTogether(tasks)).containsOnlyOnce(true);
        assertStock(10, 10, 0, 0, 0);
        assertQuota(0, 0, 0);
        assertThat(movements("ORDER_EXPIRED")).isOne();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("기한 안에 시작한 확정·취소가 먼저 잠그면, 기다리던 만료는 기한이 지났어도 아무것도 바꾸지 않는다")
    void userWinsWhenLockedFirst(boolean confirm) throws Exception {
        long orderId = order(new OrderItemRequest(productId, 2));
        LocalDateTime deadline = now().plusSeconds(2);
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", deadline, orderId);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<Boolean> expiry = tx.execute(status -> {
                userAction(confirm, orderId);
                Future<Boolean> waiting = pool.submit(() -> orderService.expire(orderId));
                sleepUntil(deadline);
                assertBlocked(waiting);
                return waiting;
            });
            assertThat(expiry.get(30, TimeUnit.SECONDS)).isFalse();
        }

        assertThat(status(orderId)).isEqualTo(confirm ? "CONFIRMED" : "CANCELLED");
        assertStock(10, confirm ? 8 : 10, 0, confirm ? 2 : 0, 0);
        assertQuota(confirm ? 2 : 0, 0, 0);
        assertThat(movements("ORDER_EXPIRED")).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("만료가 먼저 잠그면, 기다리던 확정·취소는 ORDER_EXPIRED로 거절된다")
    void expiryWinsWhenLockedFirst(boolean confirm) throws Exception {
        long orderId = order(new OrderItemRequest(productId, 2));
        passDeadline(orderId);

        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            Future<?> action = tx.execute(status -> {
                assertThat(orderService.expire(orderId)).isTrue();
                Future<?> waiting = pool.submit(() -> userAction(confirm, orderId));
                assertBlocked(waiting);
                return waiting;
            });
            assertThatThrownBy(() -> action.get(30, TimeUnit.SECONDS)).cause()
                .isInstanceOfSatisfying(BusinessException.class,
                    e -> assertThat(e.getErrorCode()).isEqualTo(OrderErrorCode.ORDER_EXPIRED));
        }

        assertThat(status(orderId)).isEqualTo("EXPIRED");
        assertStock(10, 10, 0, 0, 0);
        assertQuota(0, 0, 0);
        assertThat(movements("ORDER_EXPIRED")).isOne();
        assertThat(movements(confirm ? "ORDER_CONFIRMED" : "ORDER_CANCELLED")).isZero();
    }

    // ---- helpers ----

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private void userAction(boolean confirm, long orderId) {
        if (confirm) {
            orderService.confirm(userId, orderId);
        } else {
            orderService.cancel(userId, orderId);
        }
    }

    // 다른 트랜잭션이 잠금을 쥐고 있는 동안에는 끝나지 않아야 한다
    private static void assertBlocked(Future<?> future) {
        assertThatThrownBy(() -> future.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    }

    private void sleepUntil(LocalDateTime time) {
        while (now().isBefore(time)) {
            LockSupport.parkNanos(Duration.between(now(), time).toNanos());
        }
    }

    private long order(OrderItemRequest... items) {
        return orderService.create(userId, eventId, new CreateOrderRequest(Arrays.asList(items)),
            UUID.randomUUID().toString()).order().orderId();
    }

    private void passDeadline(long orderId) {
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", now().minusSeconds(1), orderId);
    }

    private String status(long orderId) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE order_id = ?", String.class, orderId);
    }

    private int movements(String eventType) {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM inventory_histories h JOIN orders o USING (order_id)
            WHERE o.event_id = ? AND h.event_type = ?""", Integer.class, eventId, eventType);
    }

    private static <T> List<T> runTogether(List<Callable<T>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(tasks.size())) {
            List<Future<T>> futures = tasks.stream().map(task -> pool.submit(() -> {
                start.await();
                return task.call();
            })).toList();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
