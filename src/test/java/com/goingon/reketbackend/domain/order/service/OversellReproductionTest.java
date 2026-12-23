package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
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
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 재고 행을 잠그지 않으면 초과 판매가 나는 것을 재현하고, 지금 주문 코드와 비교한다 (WBS 8.3).
 * <p>
 * 잠금 없는 주문은 이 테스트에만 있다. 재고를 읽고, 계산하고, 계산한 값을 덮어쓴다.
 * 세 경우 모두 재고 3개에 1개짜리 주문 10건을 동시에 보낸다.
 */
class OversellReproductionTest extends InventoryQuotaFixture {

    private static final int STOCK = 3;
    private static final int ORDERS = 10;

    @Autowired
    private OrderService orderService;
    @Autowired
    private Clock clock;

    @BeforeEach
    void openSale() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
        // 구매 한도가 아니라 재고만으로 판매 수량이 정해지게 한다
        jdbc.update("UPDATE products SET purchase_limit = 100 WHERE product_id = ?", productId);
        stock(productId, STOCK, 0, 0, 0);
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
    @DisplayName("잠금 없음: 재고 3개로 10개가 팔리고, 재고 숫자만 보면 1개만 팔린 것처럼 보인다")
    void oversellsWithoutLock() throws Exception {
        CountDownLatch everyoneRead = new CountDownLatch(ORDERS);

        runConcurrently(i -> orderByOverwriting(i, "", everyoneRead));

        assertThat(soldQuantity()).isEqualTo(ORDERS);
        // 모두 "3개 남음"을 읽고 같은 값(2개 남음)을 덮어썼다. 합계가 맞아 DB의 CHECK 제약도 막지 못한다
        assertStock(STOCK, 2, 1, 0, 0);
    }

    @Test
    @DisplayName("같은 코드에 FOR UPDATE만 추가: 재고만큼 3개만 팔린다")
    void lockAlonePreventsOversell() throws Exception {
        CountDownLatch everyoneRead = new CountDownLatch(ORDERS);

        runConcurrently(i -> orderByOverwriting(i, " FOR UPDATE", everyoneRead));

        assertThat(soldQuantity()).isEqualTo(STOCK);
        assertStock(STOCK, 0, STOCK, 0, 0);
    }

    @Test
    @DisplayName("지금 주문 코드: 같은 조건에서 재고만큼 3개만 팔린다")
    void currentOrderDoesNotOversell() throws Exception {
        runConcurrently(i -> orderService.create(userId, eventId,
            new CreateOrderRequest(List.of(new OrderItemRequest(productId, 1))), "current-" + i));

        assertThat(soldQuantity()).isEqualTo(STOCK);
        assertStock(STOCK, 0, STOCK, 0, 0);
    }

    /**
     * 재고를 읽고 → 계산하고 → 덮어쓰는 주문. 두 번째 인자로 잠금 여부만 바꾼다.
     * 읽은 뒤 다른 주문도 읽을 때까지 최대 0.2초 기다려 요청이 겹치는 상황을 매번 만든다.
     * 잠금이 있으면 다른 주문이 읽지 못하므로 0.2초 뒤 그대로 진행한다.
     */
    private void orderByOverwriting(int index, String lock, CountDownLatch everyoneRead) {
        tx.executeWithoutResult(status -> {
            int available = jdbc.queryForObject(
                "SELECT available_stock FROM inventories WHERE product_id = ?" + lock, Integer.class, productId);
            everyoneRead.countDown();
            awaitOthers(everyoneRead);
            if (available < 1) {
                return;
            }

            jdbc.update("UPDATE inventories SET available_stock = ?, hold_stock = ? WHERE product_id = ?",
                available - 1, STOCK - (available - 1), productId);
            LocalDateTime now = LocalDateTime.now(clock);
            jdbc.update("""
                INSERT INTO orders(user_id, event_id, order_type, total_price, reserved_at, expires_at, idempotency_key)
                VALUES (?, ?, 'FIRST_COME', 1000, ?, ?, ?)
                """, userId, eventId, now, now.plusMinutes(10), "overwrite-" + index);
            jdbc.update("""
                INSERT INTO order_items(order_id, product_id, product_name, quantity, unit_price)
                VALUES (LAST_INSERT_ID(), ?, '상품', 1, 1000)
                """, productId);
        });
    }

    private void awaitOthers(CountDownLatch everyoneRead) {
        try {
            everyoneRead.await(200, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private int soldQuantity() {
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM order_items WHERE product_id = ?",
            Integer.class, productId);
    }

    private void runConcurrently(IntConsumer order) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(ORDERS)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < ORDERS; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    order.accept(index);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        }
    }
}
