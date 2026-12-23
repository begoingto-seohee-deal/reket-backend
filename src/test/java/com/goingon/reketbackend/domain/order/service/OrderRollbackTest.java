package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 다중 상품 주문을 만들다 중간에 실패하면 앞에서 처리한 상품까지 모두 되돌리는지 실제 DB로 확인한다 (WBS 5.3.13).
 */
class OrderRollbackTest extends InventoryQuotaFixture {

    @Autowired
    private OrderService orderService;
    @Autowired
    private Clock clock;

    private long second;
    private long third;

    @BeforeEach
    void openSale() {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
        second = createProduct();
        third = createProduct();
        for (long id : List.of(productId, second, third)) {
            stock(id, 10, 0, 0, 0);
        }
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
    @DisplayName("세 번째 상품에서 실패하면 앞의 두 상품까지 주문 전 상태로 되돌리고, 같은 키로 다시 주문할 수 있다")
    void rollsBackEveryProduct() {
        // 첫 번째 상품은 한도 행이 이미 있고, 나머지 두 상품은 주문하면서 새로 만드는 상황
        Long earlierOrderId = order(UUID.randomUUID().toString(), new OrderItemRequest(productId, 1)).order().orderId();
        blockThirdItem(earlierOrderId);
        List<List<Map<String, Object>>> before = snapshot();

        String key = UUID.randomUUID().toString();
        OrderItemRequest[] items = {
            new OrderItemRequest(third, 1), new OrderItemRequest(second, 3), new OrderItemRequest(productId, 2)};

        assertThatThrownBy(() -> order(key, items))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(InventoryErrorCode.DUPLICATE_STOCK_MOVEMENT);

        assertThat(snapshot()).isEqualTo(before);

        // 원인이 사라지면 실패했던 키로 새 주문이 만들어진다
        jdbc.update("DELETE FROM inventory_histories WHERE order_id = ? AND product_id = ?", earlierOrderId, third);
        CreateOrderResult retried = order(key, items);

        assertThat(retried.created()).isTrue();
        assertStock(10, 7, 3, 0, 0);
        assertQuota(0, 3, 0);
        assertThat(jdbc.queryForList("SELECT quantity FROM order_items WHERE order_id = ? ORDER BY product_id",
            Integer.class, retried.order().orderId())).containsExactly(2, 3, 1);
    }

    /**
     * 다음 주문의 세 번째 주문 상품이 쓸 재고 이력 키를 미리 저장해, 앞의 두 상품을 모두 저장한 뒤 UNIQUE 위반으로 실패하게 한다.
     * 주문 상품은 상품 ID 순서로 저장되고 번호가 1씩 늘어난다. 번호가 어긋나면 주문이 성공해 테스트가 실패한다.
     */
    private void blockThirdItem(Long earlierOrderId) {
        long lastItemId = jdbc.queryForObject(
            "SELECT order_item_id FROM order_items WHERE order_id = ?", Long.class, earlierOrderId);
        jdbc.update("""
            INSERT INTO inventory_histories(product_id, order_id, quantity, from_state, to_state, event_type, movement_key)
            VALUES (?, ?, 1, 'AVAILABLE', 'HOLD', 'ORDER_RESERVED', ?)
            """, third, earlierOrderId, "ORDER_HOLD:" + (lastItemId + 3));
    }

    /** 이 이벤트의 재고·구매 한도·주문·주문 상품·재고 이력 전체 */
    private List<List<Map<String, Object>>> snapshot() {
        return List.of(
            rows("SELECT i.* FROM inventories i JOIN products p USING (product_id) WHERE p.event_id = ? ORDER BY 1"),
            rows("""
                SELECT q.* FROM user_product_quotas q JOIN products p USING (product_id)
                WHERE p.event_id = ? ORDER BY q.product_id"""),
            rows("SELECT * FROM orders WHERE event_id = ? ORDER BY order_id"),
            rows("""
                SELECT i.* FROM order_items i JOIN products p USING (product_id)
                WHERE p.event_id = ? ORDER BY i.order_item_id"""),
            rows("""
                SELECT h.* FROM inventory_histories h JOIN products p USING (product_id)
                WHERE p.event_id = ? ORDER BY h.movement_key"""));
    }

    private List<Map<String, Object>> rows(String sql) {
        return jdbc.queryForList(sql, eventId);
    }

    private CreateOrderResult order(String key, OrderItemRequest... items) {
        return orderService.create(userId, eventId, new CreateOrderRequest(List.of(items)), key);
    }
}
