package com.goingon.reketbackend.domain.order.support;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주문·배정·대기를 실제 서비스로 만들고, 끝난 뒤 재고·한도가 기록과 맞는지 확인하는 공통 도구 (#124, WBS 8.6~8.9).
 * 판매 중인 이벤트 하나에 여러 상품·사용자를 둔다.
 */
public abstract class StockFlowFixture extends InventoryQuotaFixture {

    @Autowired
    protected OrderService orderService;
    @Autowired
    protected AllocationService allocationService;
    @Autowired
    protected Clock clock;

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
        jdbc.update("DELETE FROM users WHERE name = ?", userName());
    }

    // ---- 상황 만들기 ----

    protected LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    protected static OrderItemRequest item(long productId, int quantity) {
        return new OrderItemRequest(productId, quantity);
    }

    protected CreateOrderResult order(long buyer, OrderItemRequest... items) {
        return orderService.create(buyer, eventId, new CreateOrderRequest(Arrays.asList(items)),
            UUID.randomUUID().toString());
    }

    protected long user() {
        String email = UUID.randomUUID() + "@example.test";
        jdbc.update("INSERT INTO users(email, password, name, phone_number) VALUES (?, 'unused', ?, '01000000000')",
            email, userName());
        return jdbc.queryForObject("SELECT user_id FROM users WHERE email = ?", Long.class, email);
    }

    private String userName() {
        return "재고흐름-" + eventId;
    }

    /** 대기 신청을 DB에 바로 넣는다. 배정은 하지 않는다. */
    protected void waiting(long user, long product, int quantity, int sequence) {
        jdbc.update("""
            INSERT INTO waitlists(user_id, product_id, queue_sequence, requested_quantity, remaining_quantity,
                                  idempotency_key) VALUES (?, ?, ?, ?, ?, ?)
            """, user, product, sequence, quantity, quantity, UUID.randomUUID().toString());
        jdbc.update("INSERT INTO user_product_quotas(product_id, user_id, waiting_quantity) VALUES (?, ?, ?)",
            product, user, quantity);
    }

    /** 보류 재고를 실제 배정 로직으로 배정하고 배정 ID를 돌려준다 */
    protected long allocated(long user, long product, int quantity) {
        waiting(user, product, quantity, 1);
        allocationService.allocate(product);
        return reservedAllocation(user, product);
    }

    protected long reservedAllocation(long user, long product) {
        return jdbc.queryForObject("""
            SELECT a.allocation_id FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
            WHERE w.user_id = ? AND w.product_id = ? AND a.status = 'RESERVED'""", Long.class, user, product);
    }

    protected void setOrderDeadline(long orderId, LocalDateTime expiresAt) {
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", expiresAt, orderId);
    }

    protected void setAllocationDeadline(long allocationId, LocalDateTime expiresAt) {
        jdbc.update("UPDATE stock_allocations SET expires_at = ? WHERE allocation_id = ?", expiresAt, allocationId);
    }

    // ---- 조회 ----

    protected String orderStatus(long orderId) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE order_id = ?", String.class, orderId);
    }

    protected String allocationStatus(long allocationId) {
        return jdbc.queryForObject("SELECT status FROM stock_allocations WHERE allocation_id = ?",
            String.class, allocationId);
    }

    /** 이 상품에 남은 재고 이동 기록 수. 반환이 몇 번 일어났는지 센다. */
    protected int movements(long product, String eventType) {
        return jdbc.queryForObject(
            "SELECT COUNT(*) FROM inventory_histories WHERE product_id = ? AND event_type = ?",
            Integer.class, product, eventType);
    }

    // ---- 검증 ----

    /** 재고와 사용자별 한도가 주문·배정·대기 기록의 합과 정확히 같아야 한다. */
    protected void assertConsistent(long product) {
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
        assertThat(sum("""
            SELECT COUNT(*) FROM inventories WHERE product_id = ? AND (available_stock < 0 OR hold_stock < 0
                OR confirmed_stock < 0 OR pending_stock < 0)""", product)).as("음수 재고").isZero();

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

    protected int sum(String sql, long product) {
        Integer value = jdbc.queryForObject(sql, Integer.class, product);
        return value == null ? 0 : value;
    }
}
