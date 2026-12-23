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
import org.springframework.test.context.TestPropertySource;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.LongFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 재고 행을 잠그지 않으면 초과 판매가 나는 것을 재현하고, 지금 주문 코드와 비교한다 (WBS 8.3).
 * <p>
 * 세 경우 모두 재고 10개에 서로 다른 사용자 100명이 1개씩 동시에 주문한다.
 * 사용자가 모두 달라 구매 한도 행은 겹치지 않는다. 요청들이 함께 바꾸는 것은 재고 행 하나뿐이다.
 * 잠금 없는 주문은 이 테스트에만 있다.
 */
// 100명이 연결 10개를 나눠 쓴다. 느린 환경에서 연결 대기 시간(운영 3초) 초과로 실패해 결과가 흐려지지 않게 늘린다.
@TestPropertySource(properties = "spring.datasource.hikari.connection-timeout=30000")
class OversellReproductionTest extends InventoryQuotaFixture {

    private static final int STOCK = 10;
    private static final int BUYERS = 100;
    private static final int CONNECTIONS = 10; // InventoryQuotaFixture의 maximum-pool-size

    @Autowired
    private OrderService orderService;
    @Autowired
    private Clock clock;

    private String emailSuffix;
    private List<Long> buyers;

    @BeforeEach
    void openSale() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
        stock(productId, STOCK, 0, 0, 0);

        emailSuffix = "-" + UUID.randomUUID() + "@example.test";
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < BUYERS; i++) {
            rows.add(new Object[]{i + emailSuffix});
        }
        jdbc.batchUpdate("""
            INSERT INTO users(email, password, name, phone_number)
            VALUES (?, 'unused', '구매자', '01000000000')""", rows);
        buyers = jdbc.queryForList("SELECT user_id FROM users WHERE email LIKE ?", Long.class, "%" + emailSuffix);
        assertThat(buyers).hasSize(BUYERS);
    }

    // 상위 클래스 정리보다 먼저 실행된다: 구매자를 참조하는 주문·이력·한도부터 지운다.
    @AfterEach
    void removeOrdersAndBuyers() {
        jdbc.update("""
            DELETE h FROM inventory_histories h JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("""
            DELETE i FROM order_items i JOIN orders o USING (order_id) WHERE o.event_id = ?""", eventId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
        jdbc.update("DELETE FROM user_product_quotas WHERE product_id = ?", productId);
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%" + emailSuffix);
    }

    @Test
    @DisplayName("잠금 없음: 100명이 동시에 주문하면 재고 10개보다 많이 팔리는데, 재고 합계는 맞아 보인다")
    void oversellsWithoutLock() throws Exception {
        CountDownLatch firstReads = new CountDownLatch(CONNECTIONS);

        everyoneOrders(buyerId -> orderByOverwriting(buyerId, "", firstReads));

        assertThat(soldQuantity()).isGreaterThan(STOCK);
        // 서로의 판매를 덮어써 재고에 기록된 판매 수량이 실제보다 적다. 합계는 맞아 DB의 CHECK 제약도 막지 못한다
        assertThat(heldStock()).isLessThan(soldQuantity());
        assertThat(availableStock() + heldStock()).isEqualTo(STOCK);
    }

    @Test
    @DisplayName("같은 코드에 FOR UPDATE만 추가: 재고만큼 10개만 팔린다")
    void lockAlonePreventsOversell() throws Exception {
        CountDownLatch firstReads = new CountDownLatch(CONNECTIONS);

        everyoneOrders(buyerId -> orderByOverwriting(buyerId, " FOR UPDATE", firstReads));

        assertThat(soldQuantity()).isEqualTo(STOCK);
        assertStock(STOCK, 0, STOCK, 0, 0);
    }

    @Test
    @DisplayName("지금 주문 코드: 100명 중 10명만 1개씩 확보하고, 90명은 재고 부족으로 주문이 만들어지지 않는다")
    void currentOrderDoesNotOversell() throws Exception {
        List<CreateOrderResult> results = everyoneOrders(buyerId -> orderService.create(buyerId, eventId,
            new CreateOrderRequest(List.of(new OrderItemRequest(productId, 1))), "order-" + buyerId));

        assertThat(results.stream().filter(CreateOrderResult::created)).hasSize(STOCK);
        assertThat(results.stream().filter(result -> !result.created())
            .map(result -> result.order().items().getFirst().unreservedReason().name()))
            .hasSize(BUYERS - STOCK).containsOnly("SOLD_OUT");

        // 주문·재고·한도·이력이 모두 같은 수량을 말한다
        assertThat(soldQuantity()).isEqualTo(STOCK);
        assertStock(STOCK, 0, STOCK, 0, 0);
        assertThat(count("SELECT COUNT(DISTINCT user_id) FROM orders JOIN order_items USING (order_id) "
            + "WHERE product_id = ?")).isEqualTo(STOCK);
        assertThat(count("SELECT SUM(held_quantity) FROM user_product_quotas WHERE product_id = ?")).isEqualTo(STOCK);
        assertThat(count("SELECT SUM(quantity) FROM inventory_histories "
            + "WHERE product_id = ? AND event_type = 'ORDER_RESERVED'")).isEqualTo(STOCK);
    }

    /**
     * 재고를 읽고 → 계산하고 → 덮어쓰는 주문. 두 번째 인자로 잠금 여부만 바꾼다.
     * 처음 10건(연결 수만큼)이 모두 읽을 때까지 최대 0.3초 기다려, 요청이 겹치는 상황을 매번 만든다.
     * 잠금이 있으면 다른 주문이 읽지 못하므로 0.3초 뒤 그대로 진행한다.
     */
    private Void orderByOverwriting(long buyerId, String lock, CountDownLatch firstReads) {
        tx.executeWithoutResult(status -> {
            int available = jdbc.queryForObject(
                "SELECT available_stock FROM inventories WHERE product_id = ?" + lock, Integer.class, productId);
            firstReads.countDown();
            awaitQuietly(firstReads);
            if (available < 1) {
                return;
            }

            jdbc.update("UPDATE inventories SET available_stock = ?, hold_stock = ? WHERE product_id = ?",
                available - 1, STOCK - (available - 1), productId);
            LocalDateTime now = LocalDateTime.now(clock);
            jdbc.update("""
                INSERT INTO orders(user_id, event_id, order_type, total_price, reserved_at, expires_at, idempotency_key)
                VALUES (?, ?, 'FIRST_COME', 1000, ?, ?, 'overwrite')
                """, buyerId, eventId, now, now.plusMinutes(10));
            jdbc.update("""
                INSERT INTO order_items(order_id, product_id, product_name, quantity, unit_price)
                VALUES (LAST_INSERT_ID(), ?, '상품', 1, 1000)
                """, productId);
        });
        return null;
    }

    private void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(300, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 100명이 모두 준비된 뒤 한꺼번에 주문한다. 한 건이라도 오류가 나면 테스트가 실패한다. */
    private <T> List<T> everyoneOrders(LongFunction<T> order) throws Exception {
        CountDownLatch ready = new CountDownLatch(BUYERS);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(BUYERS)) {
            List<Future<T>> futures = new ArrayList<>();
            for (long buyerId : buyers) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return order.apply(buyerId);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private int soldQuantity() {
        return count("SELECT COALESCE(SUM(quantity), 0) FROM order_items WHERE product_id = ?");
    }

    private int availableStock() {
        return count("SELECT available_stock FROM inventories WHERE product_id = ?");
    }

    private int heldStock() {
        return count("SELECT hold_stock FROM inventories WHERE product_id = ?");
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, productId);
    }
}
