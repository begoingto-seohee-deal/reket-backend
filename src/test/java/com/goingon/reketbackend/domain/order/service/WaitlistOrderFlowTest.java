package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.order.dto.response.OrderDetailResponse;
import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 대기 신청 → 배정 → 배정 확정(WAITLIST 주문 생성) → 주문 취소를 실제 서비스·DB로 따라가는 테스트. (#53)
 * 주문 생성기(WaitlistOrderCreatorImpl)는 mock이 아닌 실제 구현이다. 각 테스트는 롤백된다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class WaitlistOrderFlowTest {

    private static final int PRICE = 3000;

    @Autowired
    private AllocationService allocationService;
    @Autowired
    private WaitlistService waitlistService;
    @Autowired
    private OrderService orderService;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private Long buyerId;
    private Long productId;
    private Long waitlistId;
    private Long allocationId;

    @BeforeEach
    void setUp() {
        User buyer = User.create("waitlist-order@reket.com", "{bcrypt}hashed", "대기 구매자", "010-1111-1111");
        User seller = User.create("waitlist-order-seller@reket.com", "{bcrypt}hashed", "판매자", "010-2222-2222");
        userMapper.insert(buyer);
        userMapper.insert(seller);
        buyerId = buyer.getUserId();

        jdbc.update("INSERT INTO categories (name) VALUES ('대기 주문 카테고리')");
        Long categoryId = lastInsertId();
        jdbc.update("""
            INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
            VALUES (?, ?, '모찌 상점', '02-123-4567', '123-45-67890')""", seller.getUserId(), categoryId);
        Long storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("""
            INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
            VALUES (?, '대기 주문 이벤트', ?, ?, ?, ?)""",
            storeId, now.minusDays(1), now.plusDays(9), now.plusDays(10), now.plusDays(14));
        Long eventId = lastInsertId();
        jdbc.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '블루베리 모찌', ?, 5)",
            eventId, PRICE);
        productId = lastInsertId();
        // 품절 상태에서 누군가 취소해 보류 재고 2개가 생긴 상황 (total = available + hold + confirmed + pending)
        jdbc.update("""
            INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
            VALUES (?, 10, 0, 0, 8, 2)""", productId);

        waitlistId = waitlistService.apply(buyerId, new WaitlistApplyRequest(productId, 2), "wait-1")
            .waitlist().waitlistId();
        allocationService.allocate(productId);
        allocationId = jdbc.queryForObject("SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ?",
            Long.class, waitlistId);
    }

    @Test
    @DisplayName("배정을 확정하면 WAITLIST 주문이 CONFIRMED로 생기고 재고·한도가 확정으로 옮겨진다")
    void confirmCreatesWaitlistOrder() {
        assertStock(0, 2, 8, 0);   // 배정으로 pending → hold
        assertQuota(0, 2, 0);      // 대기 → 확보

        Long orderId = allocationService.confirm(buyerId, allocationId).orderId();

        // 주문: 배정 시각·만료 시각·처리 시각을 그대로 옮긴다 (DB 값끼리 비교)
        Map<String, Object> order = jdbc.queryForMap("""
            SELECT o.order_type, o.status, o.total_price, o.idempotency_key,
                   o.reserved_at = a.allocated_at AS same_reserved,
                   o.expires_at = a.expires_at AS same_expires,
                   o.confirmed_at = a.resolved_at AS same_confirmed
            FROM orders o JOIN order_items i ON i.order_id = o.order_id
            JOIN stock_allocations a ON a.allocation_id = i.allocation_id
            WHERE o.order_id = ?""", orderId);
        assertThat(order.get("order_type")).isEqualTo("WAITLIST");
        assertThat(order.get("status")).isEqualTo("CONFIRMED");
        assertThat(((Number) order.get("total_price")).longValue()).isEqualTo(2L * PRICE);
        assertThat(order.get("idempotency_key")).isEqualTo("ALLOCATION:" + allocationId);
        assertThat(List.of(order.get("same_reserved"), order.get("same_expires"), order.get("same_confirmed")))
            .allMatch(value -> ((Number) value).intValue() == 1);

        // 재고 hold → confirmed, 한도 held → confirmed, 이력 ORDER_CONFIRM:{orderItemId}
        assertStock(0, 0, 10, 0);
        assertQuota(2, 0, 0);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM inventory_histories h
            JOIN order_items i ON h.movement_key = CONCAT('ORDER_CONFIRM:', i.order_item_id)
            WHERE i.order_id = ? AND h.order_id = ? AND h.event_type = 'ORDER_CONFIRMED'
              AND h.from_state = 'HOLD' AND h.to_state = 'CONFIRMED' AND h.quantity = 2""",
            Integer.class, orderId, orderId)).isOne();

        // 배정 CONFIRMED, 대기 전량 배정·확정 → COMPLETED
        assertThat(status("stock_allocations", "allocation_id", allocationId)).isEqualTo("CONFIRMED");
        assertThat(status("waitlists", "waitlist_id", waitlistId)).isEqualTo("COMPLETED");

        // 주문 조회에도 대기 배정 구매로 보인다
        OrderDetailResponse detail = orderService.getOrder(buyerId, orderId);
        assertThat(detail.orderType()).isEqualTo(OrderType.WAITLIST);
        assertThat(detail.status()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(detail.items()).singleElement().satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
    }

    @Test
    @DisplayName("WAITLIST 주문을 취소하면 확정 재고가 pending으로 돌아가고 한도가 복구되며, 대기는 COMPLETED로 남는다")
    void cancelWaitlistOrder() {
        Long orderId = allocationService.confirm(buyerId, allocationId).orderId();

        OrderDetailResponse cancelled = orderService.cancel(buyerId, orderId);

        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        assertStock(0, 0, 8, 2);   // 다음 대기자 배정을 위해 pending으로
        assertQuota(0, 0, 0);
        assertThat(status("waitlists", "waitlist_id", waitlistId)).isEqualTo("COMPLETED");
        assertThat(status("stock_allocations", "allocation_id", allocationId)).isEqualTo("CONFIRMED");
    }

    private Long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private String status(String table, String idColumn, Long id) {
        return jdbc.queryForObject("SELECT status FROM " + table + " WHERE " + idColumn + " = ?", String.class, id);
    }

    private void assertStock(int available, int hold, int confirmed, int pending) {
        List<Integer> actual = jdbc.queryForObject("""
            SELECT available_stock, hold_stock, confirmed_stock, pending_stock, total_stock
            FROM inventories WHERE product_id = ?""",
            (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)), productId);
        assertThat(actual.subList(0, 4)).containsExactly(available, hold, confirmed, pending);
        assertThat(actual.get(4)).isEqualTo(available + hold + confirmed + pending);
    }

    private void assertQuota(int confirmed, int held, int waiting) {
        List<Integer> actual = jdbc.queryForObject("""
            SELECT confirmed_quantity, held_quantity, waiting_quantity
            FROM user_product_quotas WHERE product_id = ? AND user_id = ?""",
            (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3)), productId, buyerId);
        assertThat(actual).containsExactly(confirmed, held, waiting);
    }
}
