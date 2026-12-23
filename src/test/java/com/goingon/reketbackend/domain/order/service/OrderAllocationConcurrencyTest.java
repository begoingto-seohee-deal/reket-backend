package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 선착순 주문과 대기 배정이 같은 재고·한도를 동시에 바꾸는 경우 (NFR-008).
 * 주문 생성·배정·알림 모두 실제 구현으로 커밋하고, 끝난 뒤 재고·한도가 주문·배정·대기 기록과 맞는지 확인한다.
 */
class OrderAllocationConcurrencyTest extends InventoryQuotaFixture {

    @Autowired
    private OrderService orderService;
    @Autowired
    private AllocationService allocationService;
    @Autowired
    private Clock clock;

    @BeforeEach
    void openSale() {
        LocalDateTime now = now();
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
    }

    // 상위 클래스 정리보다 먼저 실행된다: 이 이벤트의 모든 상품·사용자 기록을 지운다.
    @AfterEach
    void removeAll() {
        String products = "(SELECT product_id FROM products WHERE event_id = ?)";
        jdbc.update("DELETE FROM inventory_histories WHERE product_id IN " + products, eventId);
        jdbc.update("DELETE i FROM order_items i JOIN orders o USING (order_id) WHERE o.event_id = ?", eventId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
        jdbc.update("""
            DELETE n FROM notifications n JOIN stock_allocations a USING (allocation_id)
            JOIN waitlists w USING (waitlist_id) WHERE w.product_id IN\s""" + products, eventId);
        jdbc.update("""
            DELETE a FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
            WHERE w.product_id IN\s""" + products, eventId);
        jdbc.update("DELETE FROM waitlists WHERE product_id IN " + products, eventId);
        jdbc.update("DELETE FROM user_product_quotas WHERE product_id IN " + products, eventId);
        jdbc.update("DELETE FROM users WHERE name = ?", "동시성-" + eventId);
    }

    @RepeatedTest(3)
    @DisplayName("배정 확정과 다른 사용자들의 주문이 겹치면, 확정은 성공하고 주문은 판매 가능 재고만큼만 성공한다")
    void confirmWhileOthersOrder() throws Exception {
        stock(productId, 3, 0, 0, 2);
        long waiter = user();
        long allocationId = allocated(waiter, productId, 2);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> allocationService.confirm(waiter, allocationId).orderId() != null);
        for (int i = 0; i < 7; i++) {
            long buyer = user();
            tasks.add(() -> order(buyer, item(productId, 1)).created());
        }
        List<Boolean> results = runTogether(tasks);

        assertThat(results.getFirst()).isTrue();
        assertThat(results.subList(1, 8).stream().filter(Boolean::booleanValue)).hasSize(3);
        assertStock(5, 0, 3, 2, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(3)
    @DisplayName("같은 사용자가 배정을 확정하면서 주문을 여러 번 보내도 구매 한도를 넘지 않는다")
    void sameUserStaysWithinLimit() throws Exception {
        stock(productId, 20, 0, 0, 2);
        long buyer = user();
        long allocationId = allocated(buyer, productId, 2);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> allocationService.confirm(buyer, allocationId).orderId() != null);
        for (int i = 0; i < 7; i++) {
            tasks.add(() -> order(buyer, item(productId, 1)).created());
        }
        List<Boolean> results = runTogether(tasks);

        // 한도 5 = 배정 2 + 주문 3
        assertThat(results.getFirst()).isTrue();
        assertThat(results.subList(1, 8).stream().filter(Boolean::booleanValue)).hasSize(3);
        assertStock(22, 17, 3, 2, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(3)
    @DisplayName("품절 상품의 주문이 취소되는 순간 새 주문이 몰려도, 돌아온 재고는 기존 대기자가 받는다")
    void returnedStockIsNotTakenByNewOrders() throws Exception {
        stock(productId, 2, 0, 0, 0);
        long seller = user();
        long orderId = order(seller, item(productId, 2)).order().orderId();
        long waiter = user();
        waiting(waiter, productId, 2, 1);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> orderService.cancel(seller, orderId) != null);
        for (int i = 0; i < 7; i++) {
            long buyer = user();
            tasks.add(() -> order(buyer, item(productId, 1)).created());
        }
        List<Boolean> results = runTogether(tasks);

        assertThat(results).containsExactly(true, false, false, false, false, false, false, false);
        assertThat(reservedAllocation(waiter, productId)).isPositive();
        assertStock(2, 0, 2, 0, 0);
        assertConsistent(productId);
    }

    @RepeatedTest(3)
    @DisplayName("상품 순서를 뒤섞은 주문·만료와 각 상품의 배정 확정·거절이 겹쳐도 교착 없이 끝나고 수량이 맞는다")
    void multiProductHasNoDeadlock() throws Exception {
        long second = createProduct();
        stock(productId, 6, 0, 0, 2);
        stock(second, 6, 0, 0, 2);
        long expiring = user();
        long expiringOrder = order(expiring, item(productId, 1), item(second, 1)).order().orderId();
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", now().minusSeconds(1), expiringOrder);
        long waiter = user();
        long first = allocated(waiter, productId, 2);
        long other = allocated(waiter, second, 2);

        List<Callable<Boolean>> tasks = new ArrayList<>();
        tasks.add(() -> allocationService.confirm(waiter, first).orderId() != null);
        tasks.add(() -> allocationService.reject(waiter, other) != null);
        tasks.add(() -> orderService.expire(expiringOrder));
        for (int i = 0; i < 5; i++) {
            long buyer = user();
            OrderItemRequest[] items = i % 2 == 0
                ? new OrderItemRequest[]{item(productId, 1), item(second, 1)}
                : new OrderItemRequest[]{item(second, 1), item(productId, 1)};
            tasks.add(() -> order(buyer, items).created());
        }

        // 두 상품 모두 판매 가능 재고가 5개라 주문 5건이 모두 확보된다
        assertThat(runTogether(tasks)).hasSize(8).containsOnly(true);
        assertConsistent(productId);
        assertConsistent(second);
    }

    // ---- 상황 만들기 ----

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static OrderItemRequest item(long productId, int quantity) {
        return new OrderItemRequest(productId, quantity);
    }

    private CreateOrderResult order(long buyer, OrderItemRequest... items) {
        return orderService.create(buyer, eventId, new CreateOrderRequest(Arrays.asList(items)),
            UUID.randomUUID().toString());
    }

    private long user() {
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users(email, password, name, phone_number) VALUES (?, 'unused', ?, '01000000000')",
            email, "동시성-" + eventId);
        return jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private void waiting(long user, long product, int quantity, int sequence) {
        jdbc.update("""
            INSERT INTO waitlists(user_id, product_id, queue_sequence, requested_quantity, remaining_quantity,
                                  idempotency_key) VALUES (?, ?, ?, ?, ?, ?)
            """, user, product, sequence, quantity, quantity, UUID.randomUUID().toString());
        jdbc.update("INSERT INTO user_product_quotas(product_id, user_id, waiting_quantity) VALUES (?, ?, ?)",
            product, user, quantity);
    }

    /** 보류 재고를 실제 배정 로직으로 배정하고 배정 ID를 돌려준다 */
    private long allocated(long user, long product, int quantity) {
        waiting(user, product, quantity, 1);
        allocationService.allocate(product);
        return reservedAllocation(user, product);
    }

    private long reservedAllocation(long user, long product) {
        return jdbc.queryForObject("""
            SELECT a.allocation_id FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
            WHERE w.user_id = ? AND w.product_id = ? AND a.status = 'RESERVED'""", Long.class, user, product);
    }

    // ---- 검증 ----

    /** 재고와 사용자별 한도가 주문·배정·대기 기록의 합과 정확히 같아야 한다. */
    private void assertConsistent(long product) {
        int orderHeld = sum("SELECT SUM(i.quantity) FROM order_items i JOIN orders o USING (order_id) "
            + "WHERE i.product_id = ? AND o.status = 'RESERVED'", product);
        int orderConfirmed = sum("SELECT SUM(i.quantity) FROM order_items i JOIN orders o USING (order_id) "
            + "WHERE i.product_id = ? AND o.status = 'CONFIRMED'", product);
        int allocationHeld = sum("SELECT SUM(a.quantity) FROM stock_allocations a JOIN waitlists w USING (waitlist_id) "
            + "WHERE w.product_id = ? AND a.status = 'RESERVED'", product);
        assertThat(sum("SELECT hold_stock FROM inventories WHERE product_id = ?", product))
            .as("hold").isEqualTo(orderHeld + allocationHeld);
        assertThat(sum("SELECT confirmed_stock FROM inventories WHERE product_id = ?", product))
            .as("confirmed").isEqualTo(orderConfirmed);
        assertThat(sum("SELECT total_stock - available_stock - hold_stock - confirmed_stock - pending_stock "
            + "FROM inventories WHERE product_id = ?", product)).as("재고 합계").isZero();

        assertThat(jdbc.queryForList("""
            SELECT q.user_id FROM user_product_quotas q JOIN products p USING (product_id)
            WHERE q.product_id = ? AND (
                q.confirmed_quantity + q.held_quantity + q.waiting_quantity > p.purchase_limit
                OR q.confirmed_quantity <> (SELECT COALESCE(SUM(i.quantity), 0) FROM order_items i JOIN orders o USING (order_id)
                    WHERE i.product_id = q.product_id AND o.user_id = q.user_id AND o.status = 'CONFIRMED')
                OR q.held_quantity <> (SELECT COALESCE(SUM(i.quantity), 0) FROM order_items i JOIN orders o USING (order_id)
                    WHERE i.product_id = q.product_id AND o.user_id = q.user_id AND o.status = 'RESERVED')
                  + (SELECT COALESCE(SUM(a.quantity), 0) FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
                    WHERE w.product_id = q.product_id AND w.user_id = q.user_id AND a.status = 'RESERVED')
                OR q.waiting_quantity <> (SELECT COALESCE(SUM(w.remaining_quantity), 0) FROM waitlists w
                    WHERE w.product_id = q.product_id AND w.user_id = q.user_id AND w.status = 'ACTIVE'))
            """, Long.class, product)).as("한도가 기록과 다른 사용자").isEmpty();
    }

    private int sum(String sql, long product) {
        Integer value = jdbc.queryForObject(sql, Integer.class, product);
        return value == null ? 0 : value;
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
