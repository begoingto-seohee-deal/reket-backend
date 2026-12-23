package com.goingon.reketbackend.domain.inventory.batch;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.dto.QuotaMismatch;
import com.goingon.reketbackend.domain.inventory.dto.StockMismatch;
import com.goingon.reketbackend.domain.inventory.scheduler.ReconciliationScheduler;
import com.goingon.reketbackend.domain.inventory.service.ReconciliationService;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.service.OrderService;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** 재고·구매 한도 대사 (WBS 8.13~8.15, #121). 다른 테스트의 데이터가 섞이지 않게 이 테스트의 상품만 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class ReconciliationJobTest extends InventoryQuotaFixture {

    @Autowired
    private ReconciliationService reconciliation;
    @Autowired
    private ReconciliationScheduler scheduler;
    @Autowired
    private OrderService orderService;
    @Autowired
    private WaitlistService waitlistService;
    @Autowired
    private AllocationService allocationService;
    @Autowired
    private Clock clock;

    @BeforeEach
    void openSale() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
    }

    // 상위 클래스 정리보다 먼저 실행된다: 상품·사용자를 참조하는 주문부터 지운다.
    @AfterEach
    void removeOrders() {
        jdbc.update("DELETE h FROM inventory_histories h JOIN orders o USING (order_id) WHERE o.event_id = ?", eventId);
        jdbc.update("DELETE i FROM order_items i JOIN orders o USING (order_id) WHERE o.event_id = ?", eventId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
    }

    @Test
    @DisplayName("임시 확보·확정·취소된 주문과 배정·대기가 섞여 있어도, 정상 데이터는 불일치가 없다")
    void normalFlowHasNoMismatch() {
        stock(productId, 3, 0, 0, 0);
        long confirmed = order(1);
        orderService.confirm(userId, confirmed);
        long toCancel = order(1);
        order(1); // 임시 확보로 남긴다
        waitlistService.apply(userId, new WaitlistApplyRequest(productId, 2), UUID.randomUUID().toString());
        orderService.cancel(userId, toCancel); // 돌아온 1개가 대기 2개 중 1개에 배정된다

        // 임시 확보 = 주문 1 + 배정 1, 확정 1, 대기 1
        assertStock(3, 0, 2, 1, 0);
        assertQuota(1, 2, 1);
        assertNoMismatch();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"CONFIRMED", "REJECTED", "EXPIRED"})
    @DisplayName("배정이 확정·거절·만료된 뒤에도 정상 데이터는 불일치가 없다")
    void resolvedAllocationHasNoMismatch(String result) {
        stock(productId, 2, 0, 0, 0);
        long orderId = order(2);
        waitlistService.apply(userId, new WaitlistApplyRequest(productId, 3), UUID.randomUUID().toString());
        orderService.cancel(userId, orderId); // 돌아온 2개가 대기 3개 중 2개에 배정된다
        assertQuota(0, 2, 1);
        long allocationId = jdbc.queryForObject("SELECT allocation_id FROM stock_allocations "
            + "JOIN waitlists USING (waitlist_id) WHERE product_id = ?", Long.class, productId);

        switch (result) {
            case "CONFIRMED" -> allocationService.confirm(userId, allocationId);
            case "REJECTED" -> allocationService.reject(userId, allocationId);
            default -> {
                LocalDateTime now = LocalDateTime.now(clock);
                jdbc.update("UPDATE stock_allocations SET allocated_at = ?, expires_at = ? WHERE allocation_id = ?",
                    now.minusHours(4), now.minusHours(1), allocationId);
                assertThat(allocationService.expire(allocationId)).isTrue();
            }
        }

        assertThat(jdbc.queryForObject("SELECT status FROM stock_allocations WHERE allocation_id = ?",
            String.class, allocationId)).isEqualTo(result);
        if (result.equals("CONFIRMED")) {
            assertStock(2, 0, 0, 2, 0);
            assertQuota(2, 0, 1); // 못 받은 1개는 계속 대기한다
        } else {
            assertStock(2, 2, 0, 0, 0);
            assertQuota(0, 0, 0); // 남은 대기도 함께 취소된다
        }
        assertNoMismatch();
    }

    @Test
    @DisplayName("재고 10개에 100개가 팔린 초과 판매를 찾는다 (재고 합계는 맞아 DB 제약은 통과한 상태)")
    void findsOversoldProduct() {
        stock(productId, 0, 10, 0, 0);
        insertOrder("RESERVED", 100);
        seedQuota(0, 100, 0);

        assertThat(reconciliation.findStockMismatches(List.of(productId)))
            .containsExactly(new StockMismatch(productId, 10, 100, 0, 0));
        assertThat(reconciliation.findQuotaMismatches(List.of(productId))).isEmpty();
    }

    @Test
    @DisplayName("확정 재고가 확정 주문과 다르면 찾는다. 취소·만료된 주문은 세지 않는다")
    void findsConfirmedStockMismatch() {
        stock(productId, 5, 0, 5, 0);
        insertOrder("CONFIRMED", 3);
        insertOrder("CANCELLED", 1);
        insertOrder("EXPIRED", 1);

        assertThat(reconciliation.findStockMismatches(List.of(productId)))
            .containsExactly(new StockMismatch(productId, 0, 0, 5, 3));
    }

    @Test
    @DisplayName("한도의 임시 확보·확정·대기 수량이 실제와 다르면 찾는다")
    void findsQuotaMismatch() {
        stock(productId, 0, 2, 1, 0);
        insertOrder("CONFIRMED", 1);
        allocation(2);
        seedQuota(0, 1, 1);

        assertThat(reconciliation.findQuotaMismatches(List.of(productId)))
            .containsExactly(new QuotaMismatch(productId, userId, 1, 2, 0, 1, 1, 0));
        assertThat(reconciliation.findStockMismatches(List.of(productId))).isEmpty();
    }

    @Test
    @DisplayName("주문은 있는데 한도 행이 아예 없어도 찾는다")
    void findsMissingQuotaRow() {
        stock(productId, 0, 2, 0, 0);
        insertOrder("RESERVED", 2);

        assertThat(reconciliation.findQuotaMismatches(List.of(productId)))
            .containsExactly(new QuotaMismatch(productId, userId, 0, 2, 0, 0, 0, 0));
    }

    @Test
    @DisplayName("주문·확정·취소가 동시에 처리되는 중에 대사해도 정상 데이터를 불일치로 알리지 않는다")
    void noFalseAlarmWhileOrdering() throws Exception {
        jdbc.update("UPDATE products SET purchase_limit = 1000 WHERE product_id = ?", productId);
        stock(productId, 100, 0, 0, 0);
        int buyers = 4;
        int checksWhileOrdering = 0;

        try (ExecutorService pool = Executors.newFixedThreadPool(buyers)) {
            List<Future<?>> orders = new ArrayList<>();
            for (int i = 0; i < buyers; i++) {
                orders.add(pool.submit(() -> {
                    for (int n = 0; n < 25; n++) {
                        long orderId = order(1);
                        if (n % 2 == 0) {
                            orderService.confirm(userId, orderId);
                        }
                        orderService.cancel(userId, orderId);
                    }
                }));
            }
            while (orders.stream().anyMatch(future -> !future.isDone())) {
                assertNoMismatch();
                checksWhileOrdering++;
            }
            for (Future<?> future : orders) {
                future.get();
            }
        }

        assertThat(checksWhileOrdering).isGreaterThan(10);
        assertStock(100, 100, 0, 0, 0);
        assertNoMismatch();
    }

    @Test
    @DisplayName("스케줄러가 Job을 반복 실행하면 매번 불일치를 로그로 남기고, 데이터는 고치지 않는다")
    void schedulerLogsMismatchEveryRun(CapturedOutput output) {
        stock(productId, 0, 10, 0, 0);
        insertOrder("RESERVED", 12);
        String stockLog = "재고 불일치 StockMismatch[productId=" + productId + ", storedHold=10, actualHold=12";
        String quotaLog = "구매 한도 불일치 QuotaMismatch[productId=" + productId + ", userId=" + userId
            + ", storedHeld=0, actualHeld=12";

        scheduler.reconcile();
        assertThat(output.getOut()).containsOnlyOnce(stockLog).containsOnlyOnce(quotaLog);

        scheduler.reconcile();
        assertThat(output.getOut().split(Pattern.quote(stockLog), -1)).hasSize(3);
        assertThat(output.getOut()).doesNotContain("대사 실행 실패", "끝까지 실행되지 못함");
        assertStock(10, 0, 10, 0, 0);
        assertThat(quotaCount()).isZero();
    }

    private void assertNoMismatch() {
        assertThat(reconciliation.findStockMismatches(List.of(productId))).isEmpty();
        assertThat(reconciliation.findQuotaMismatches(List.of(productId))).isEmpty();
    }

    private long order(int quantity) {
        return orderService.create(userId, eventId,
            new CreateOrderRequest(List.of(new OrderItemRequest(productId, quantity))), UUID.randomUUID().toString())
            .order().orderId();
    }

    /** 재고·한도를 건드리지 않고 주문만 남겨, 저장된 수량과 어긋난 상황을 만든다. */
    private void insertOrder(String status, int quantity) {
        tx.executeWithoutResult(transaction -> {
            LocalDateTime now = LocalDateTime.now(clock);
            jdbc.update("""
                INSERT INTO orders(user_id, event_id, order_type, status, total_price, reserved_at, expires_at,
                                   idempotency_key)
                VALUES (?, ?, 'FIRST_COME', ?, 1000, ?, ?, ?)
                """, userId, eventId, status, now, now.plusMinutes(10), UUID.randomUUID().toString());
            jdbc.update("""
                INSERT INTO order_items(order_id, product_id, product_name, quantity, unit_price)
                VALUES (LAST_INSERT_ID(), ?, '상품', ?, 1000)
                """, productId, quantity);
        });
    }
}
