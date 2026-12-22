package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class OrderConcurrencyTest extends InventoryQuotaFixture {

    private static final int THREADS = 10;

    @Autowired
    private OrderService orderService;
    @Autowired
    private Clock clock;

    @BeforeEach
    void openSale() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
    }

    // 상위 클래스 정리보다 먼저 실행된다: 주문을 참조하는 이력부터 지운다.
    @AfterEach
    void removeOrders() {
        jdbc.update("""
            DELETE h FROM inventory_histories h JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("""
            DELETE i FROM order_items i JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
    }

    @Test
    @DisplayName("재고 3개에 동시 주문 10건: 3건만 확보되고 초과 판매가 없다")
    void noOversell() throws Exception {
        stock(productId, 3, 0, 0, 0);

        List<CreateOrderResult> results = runConcurrently(1);

        assertThat(results.stream().filter(CreateOrderResult::created)).hasSize(3);
        assertStock(3, 0, 3, 0, 0);
        assertQuota(0, 3, 0);
        assertThat(heldHistoryCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("한도 5개에 동시 주문 10건(각 1개): 5건만 확보되고 한도를 넘지 않는다")
    void noLimitOverrun() throws Exception {
        stock(productId, 100, 0, 0, 0);

        List<CreateOrderResult> results = runConcurrently(1);

        assertThat(results.stream().filter(CreateOrderResult::created)).hasSize(5);
        assertThat(results.stream().filter(r -> !r.created())
            .map(r -> r.order().items().getFirst().unreservedReason().name()))
            .containsOnly("LIMIT_EXCEEDED");
        assertStock(100, 95, 5, 0, 0);
        assertQuota(0, 5, 0);
    }

    private List<CreateOrderResult> runConcurrently(int quantity) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CreateOrderResult>> futures = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            String key = "concurrent-" + i;
            futures.add(pool.submit(() -> {
                start.await();
                return orderService.create(userId, eventId,
                    new CreateOrderRequest(List.of(new OrderItemRequest(productId, quantity))), key);
            }));
        }
        start.countDown();
        List<CreateOrderResult> results = new ArrayList<>();
        for (Future<CreateOrderResult> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    private int heldHistoryCount() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM inventory_histories
            WHERE product_id = ? AND event_type = 'ORDER_RESERVED' AND movement_key LIKE 'ORDER_HOLD:%'""",
            Integer.class, productId);
    }
}
