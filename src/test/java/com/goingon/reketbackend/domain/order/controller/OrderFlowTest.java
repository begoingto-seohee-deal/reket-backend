package com.goingon.reketbackend.domain.order.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 실제 컨트롤러·서비스·DB를 거치는 주문 흐름 테스트. 각 테스트는 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class OrderFlowTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private Long userId;
    private String bearer;
    private String otherBearer;
    private String sellerBearer;
    private Long storeId;
    private Long eventId;
    private Long blueberryId; // 재고 2, 한도 5, 3000원
    private Long strawberryId; // 재고 10, 한도 3, 1500원

    @BeforeEach
    void setUp() {
        User buyer = User.create("order-flow@reket.com", "{bcrypt}hashed", "구매자", "010-1111-1111");
        User other = User.create("order-other@reket.com", "{bcrypt}hashed", "다른 사용자", "010-3333-3333");
        User seller = User.create("order-seller@reket.com", "{bcrypt}hashed", "판매자", "010-2222-2222");
        userMapper.insert(buyer);
        userMapper.insert(other);
        userMapper.insert(seller);
        userId = buyer.getUserId();
        bearer = "Bearer " + jwtProvider.createAccessToken(userId);
        otherBearer = "Bearer " + jwtProvider.createAccessToken(other.getUserId());
        sellerBearer = "Bearer " + jwtProvider.createAccessToken(seller.getUserId());

        jdbc.update("INSERT INTO categories (name) VALUES ('주문 흐름 카테고리')");
        Long categoryId = lastInsertId();
        jdbc.update("""
            INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
            VALUES (?, ?, '모찌 상점', '02-123-4567', '123-45-67890')""", seller.getUserId(), categoryId);
        storeId = lastInsertId();
        eventId = insertEvent(now().minusHours(1), now().plusDays(1));
        blueberryId = insertProduct(eventId, "블루베리 모찌", 3000, 5, 2);
        strawberryId = insertProduct(eventId, "딸기 모찌", 1500, 3, 10);
    }

    @Test
    @DisplayName("주문 생성: 상품별로 재고·한도 안에서만 확보하고 미확보 사유를 알려 준다")
    void createPartially() throws Exception {
        String body = create("key-1", item(strawberryId, 4), item(blueberryId, 3))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.status").value("RESERVED"))
            .andExpect(jsonPath("$.data.totalPrice").value(2 * 3000 + 3 * 1500))
            // productId 오름차순: 블루베리(먼저 생성) → 딸기
            .andExpect(jsonPath("$.data.items[0].productId").value(blueberryId.intValue()))
            .andExpect(jsonPath("$.data.items[0].reservedQuantity").value(2))
            .andExpect(jsonPath("$.data.items[0].unreservedQuantity").value(1))
            .andExpect(jsonPath("$.data.items[0].unreservedReason").value("SOLD_OUT"))
            .andExpect(jsonPath("$.data.items[1].reservedQuantity").value(3))
            .andExpect(jsonPath("$.data.items[1].unreservedReason").value("LIMIT_EXCEEDED"))
            .andReturn().getResponse().getContentAsString();

        long orderId = orderId(body);
        LocalDateTime expiresAt = jdbc.queryForObject(
            "SELECT expires_at FROM orders WHERE order_id = ?", LocalDateTime.class, orderId);
        LocalDateTime reservedAt = jdbc.queryForObject(
            "SELECT reserved_at FROM orders WHERE order_id = ?", LocalDateTime.class, orderId);
        assertThat(expiresAt).isEqualTo(reservedAt.plusMinutes(10));
        assertStock(blueberryId, 0, 2, 0, 0);
        assertStock(strawberryId, 7, 3, 0, 0);
        assertHeld(blueberryId, 2);
        assertHeld(strawberryId, 3);
        assertThat(jdbc.queryForList("""
            SELECT h.movement_key FROM inventory_histories h
            JOIN order_items i ON h.movement_key = CONCAT('ORDER_HOLD:', i.order_item_id)
            WHERE i.order_id = ? AND h.order_id = ? AND h.event_type = 'ORDER_RESERVED'
            """, String.class, orderId, orderId)).hasSize(2);
    }

    @Test
    @DisplayName("주문 생성: 하나도 확보하지 못하면 주문을 만들지 않고 200으로 사유를 알려 준다")
    void createNothingReserved() throws Exception {
        jdbc.update("UPDATE inventories SET available_stock = 0, confirmed_stock = 2 WHERE product_id = ?",
            blueberryId);

        create("key-1", item(blueberryId, 1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.orderId").value(nullValue()))
            .andExpect(jsonPath("$.data.totalPrice").value(0))
            .andExpect(jsonPath("$.data.items[0].reservedQuantity").value(0))
            .andExpect(jsonPath("$.data.items[0].unreservedReason").value("SOLD_OUT"));

        assertThat(orderCount()).isZero();
        assertNoQuotaRow(blueberryId);
    }

    @Test
    @DisplayName("주문 생성: 일부 상품만 품절이면 품절 상품은 한도 행을 만들지 않고, 나머지는 재고·한도 안에서 확보한다")
    void createSkipsQuotaOnlyForSoldOutItem() throws Exception {
        jdbc.update("UPDATE inventories SET available_stock = 0, confirmed_stock = 2 WHERE product_id = ?",
            blueberryId);

        create("key-1", item(blueberryId, 1), item(strawberryId, 4))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.totalPrice").value(3 * 1500))
            .andExpect(jsonPath("$.data.items[0].reservedQuantity").value(0))
            .andExpect(jsonPath("$.data.items[0].unreservedReason").value("SOLD_OUT"))
            .andExpect(jsonPath("$.data.items[1].reservedQuantity").value(3))
            .andExpect(jsonPath("$.data.items[1].unreservedReason").value("LIMIT_EXCEEDED"));

        assertNoQuotaRow(blueberryId);
        assertHeld(strawberryId, 3);
    }

    @Test
    @DisplayName("주문 생성: 품절로 끝난 뒤에도 같은 상품에 대기 신청할 수 있다")
    void canJoinWaitlistAfterSoldOut() throws Exception {
        jdbc.update("UPDATE inventories SET available_stock = 0, confirmed_stock = 2 WHERE product_id = ?",
            blueberryId);
        create("key-1", item(blueberryId, 1)).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/waitlists").header("Authorization", bearer)
                .header("Idempotency-Key", "wait-1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":%d,\"quantity\":1}".formatted(blueberryId)))
            .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject(
            "SELECT waiting_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
            Integer.class, blueberryId, userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("주문 생성: 보류(pending) 재고는 대기자 몫이라 신규 주문이 확보하지 않는다")
    void createDoesNotUsePendingStock() throws Exception {
        jdbc.update("UPDATE inventories SET available_stock = 0, pending_stock = 2 WHERE product_id = ?",
            blueberryId);

        create("key-1", item(blueberryId, 1))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].unreservedReason").value("SOLD_OUT"));
        assertStock(blueberryId, 0, 0, 0, 2);
    }

    @Test
    @DisplayName("주문 생성: 같은 Idempotency-Key 재요청은 처음 주문을 200으로 돌려주고 재고를 다시 잡지 않는다")
    void createIdempotent() throws Exception {
        long first = orderId(create("key-1", item(strawberryId, 2))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());

        create("key-1", item(strawberryId, 2))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.orderId").value((int) first))
            .andExpect(jsonPath("$.data.items[0].reservedQuantity").value(2));

        assertStock(strawberryId, 8, 2, 0, 0);
        assertThat(orderCount()).isOne();
    }

    @Test
    @DisplayName("주문 생성: 같은 키로 다른 이벤트를 주문하면 409")
    void createIdempotencyConflict() throws Exception {
        create("key-1", item(strawberryId, 1)).andExpect(status().isCreated());
        Long otherEvent = insertEvent(now().minusHours(1), now().plusDays(1));
        Long otherProduct = insertProduct(otherEvent, "다른 상품", 1000, 5, 5);

        mockMvc.perform(post("/api/v1/events/{eventId}/orders", otherEvent)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(item(otherProduct, 1))))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
    }

    @Test
    @DisplayName("주문 생성: 판매 시작 정각부터 가능하고 종료 정각부터 불가")
    void createOnlyDuringSale() throws Exception {
        jdbc.update("UPDATE sale_events SET start_at = ? WHERE event_id = ?", now().plusMinutes(30), eventId);
        create("key-1", item(strawberryId, 1))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("EVENT_NOT_ON_SALE"));

        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ? WHERE event_id = ?",
            now().minusDays(1), now().minusSeconds(1), eventId);
        create("key-2", item(strawberryId, 1))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("EVENT_NOT_ON_SALE"));
    }

    @Test
    @DisplayName("주문 생성: 잘못된 요청은 400")
    void createRejectsInvalidRequest() throws Exception {
        create("key-1", item(strawberryId, 1), item(strawberryId, 2))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("DUPLICATE_ORDER_ITEM"));
        create("key-2", item(strawberryId, 0))
            .andExpect(status().isBadRequest());
        create("key-3")
            .andExpect(status().isBadRequest());

        Long otherEvent = insertEvent(now().minusHours(1), now().plusDays(1));
        Long foreign = insertProduct(otherEvent, "다른 이벤트 상품", 1000, 5, 5);
        create("key-4", item(foreign, 1))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_ORDER_ITEM"));

        mockMvc.perform(post("/api/v1/events/{eventId}/orders", eventId)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(item(strawberryId, 1))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        // 대기 배정 주문이 쓰는 접두사는 막는다 (그 배정의 확정이 UNIQUE 위반으로 막히지 않게)
        create("ALLOCATION:1", item(strawberryId, 1))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("RESERVED_IDEMPOTENCY_KEY"));
        assertThat(orderCount()).isZero();
    }

    @Test
    @DisplayName("구매 확정: 임시 확보 → 확정으로 옮기고, 다시 확정해도 같은 결과")
    void confirm() throws Exception {
        long orderId = createOrder(item(strawberryId, 2));

        action(orderId, "confirm")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
            .andExpect(jsonPath("$.data.confirmedAt").isNotEmpty());
        action(orderId, "confirm").andExpect(status().isOk());

        assertStock(strawberryId, 8, 0, 2, 0);
        assertQuota(strawberryId, 2, 0);
    }

    @Test
    @DisplayName("구매 확정: 만료 시각 정각부터 409 ORDER_EXPIRED, 다른 사용자 403, 없는 주문 404")
    void confirmRejected() throws Exception {
        long orderId = createOrder(item(strawberryId, 2));

        mockMvc.perform(post("/api/v1/orders/{orderId}/confirm", orderId)
                .header(HttpHeaders.AUTHORIZATION, otherBearer))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ORDER_ACCESS_DENIED"));
        action(Long.MAX_VALUE, "confirm").andExpect(status().isNotFound());

        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", now(), orderId);
        action(orderId, "confirm")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ORDER_EXPIRED"));
        assertStock(strawberryId, 8, 2, 0, 0);
    }

    @Test
    @DisplayName("주문 취소: 미확정 주문은 임시 확보 재고를 pending으로 돌리고 한도를 복구한다")
    void cancelReserved() throws Exception {
        long orderId = createOrder(item(blueberryId, 1), item(strawberryId, 2));

        action(orderId, "cancel")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("CANCELLED"))
            .andExpect(jsonPath("$.data.cancelledAt").isNotEmpty());
        action(orderId, "cancel").andExpect(status().isOk());

        assertStock(blueberryId, 1, 0, 0, 1);
        assertStock(strawberryId, 8, 0, 0, 2);
        assertQuota(strawberryId, 0, 0);
        assertThat(jdbc.queryForObject("""
            SELECT COUNT(*) FROM inventory_histories
            WHERE order_id = ? AND event_type = 'ORDER_CANCELLED' AND movement_key LIKE 'ORDER_CANCEL:%'
            """, Integer.class, orderId)).isEqualTo(2);
        action(orderId, "confirm")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("INVALID_ORDER_STATUS"));
    }

    @Test
    @DisplayName("주문 취소: 확정 주문은 취소 기한 정각 전까지만 가능하고 확정 재고를 pending으로 돌린다")
    void cancelConfirmed() throws Exception {
        long orderId = createOrder(item(strawberryId, 2));
        action(orderId, "confirm").andExpect(status().isOk());

        jdbc.update("UPDATE sale_events SET cancel_deadline_at = ? WHERE event_id = ?", now(), eventId);
        action(orderId, "cancel")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CANCEL_DEADLINE_PASSED"));

        jdbc.update("UPDATE sale_events SET cancel_deadline_at = ? WHERE event_id = ?",
            now().plusHours(1), eventId);
        action(orderId, "cancel").andExpect(status().isOk());
        assertStock(strawberryId, 8, 0, 0, 2);
        assertQuota(strawberryId, 0, 0);
    }

    @Test
    @DisplayName("조회: 만료 시각이 지난 RESERVED는 EXPIRED로 보이고 상태 필터에도 반영된다")
    void listAndDetail() throws Exception {
        long expired = createKeyedOrder("key-a", item(strawberryId, 1));
        long active = createKeyedOrder("key-b", item(blueberryId, 1));
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", now(), expired);

        mockMvc.perform(get("/api/v1/orders/{orderId}", expired).header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("EXPIRED"))
            .andExpect(jsonPath("$.data.eventTitle").value("주문 이벤트"))
            .andExpect(jsonPath("$.data.items[0].quantity").value(1));
        mockMvc.perform(get("/api/v1/orders/{orderId}", expired).header(HttpHeaders.AUTHORIZATION, otherBearer))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.content[0].itemCount").value(1));
        mockMvc.perform(get("/api/v1/orders").param("status", "EXPIRED").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) expired));
        mockMvc.perform(get("/api/v1/orders").param("status", "RESERVED").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) active));
        mockMvc.perform(get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION, otherBearer))
            .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/api/v1/orders").param("size", "101").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("판매자 주문 목록: 자기 이벤트 주문만 최신순으로 상품과 함께 보이고 구매자 정보는 없다")
    void eventOrders() throws Exception {
        long first = createKeyedOrder("key-a", item(strawberryId, 2), item(blueberryId, 1));
        long second = createKeyedOrder("key-b", item(strawberryId, 1));
        Long otherEventId = insertEvent(now().minusHours(1), now().plusDays(1));
        jdbc.update("""
            INSERT INTO orders (user_id, event_id, order_type, status, total_price, reserved_at, expires_at, idempotency_key)
            VALUES (?, ?, 'FIRST_COME', 'RESERVED', 1000, ?, ?, 'key-other-event')""",
            userId, otherEventId, now(), now().plusMinutes(10));

        String body = eventOrders(sellerBearer, eventId, "")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(2))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) second))
            .andExpect(jsonPath("$.data.content[0].items.length()").value(1))
            .andExpect(jsonPath("$.data.content[1].orderId").value((int) first))
            .andExpect(jsonPath("$.data.content[1].orderType").value("FIRST_COME"))
            .andExpect(jsonPath("$.data.content[1].totalPrice").value(3000 + 2 * 1500))
            .andExpect(jsonPath("$.data.content[1].items.length()").value(2))
            .andExpect(jsonPath("$.data.content[1].items[0].productId").value(blueberryId.intValue()))
            .andExpect(jsonPath("$.data.content[1].items[0].quantity").value(1))
            .andExpect(jsonPath("$.data.content[1].items[1].productName").value("딸기 모찌"))
            .andExpect(jsonPath("$.data.content[1].items[1].quantity").value(2))
            .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("userId", "구매자", "order-flow@reket.com", "010-1111-1111", "key-a");

        eventOrders(sellerBearer, eventId, "?page=2&size=1")
            .andExpect(jsonPath("$.data.content.length()").value(1))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) first))
            .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("판매자 주문 목록: 만료 시각이 지난 RESERVED는 EXPIRED로 보이고 상태 필터에도 반영된다")
    void eventOrdersByStatus() throws Exception {
        long expired = createKeyedOrder("key-a", item(strawberryId, 1));
        long active = createKeyedOrder("key-b", item(blueberryId, 1));
        jdbc.update("UPDATE orders SET expires_at = ? WHERE order_id = ?", now(), expired);

        eventOrders(sellerBearer, eventId, "?status=EXPIRED")
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) expired))
            .andExpect(jsonPath("$.data.content[0].status").value("EXPIRED"));
        eventOrders(sellerBearer, eventId, "?status=RESERVED")
            .andExpect(jsonPath("$.data.totalElements").value(1))
            .andExpect(jsonPath("$.data.content[0].orderId").value((int) active));
        eventOrders(sellerBearer, eventId, "?status=CONFIRMED")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.totalElements").value(0))
            .andExpect(jsonPath("$.data.content.length()").value(0));
    }

    @Test
    @DisplayName("판매자 주문 목록: 비로그인 401, 상점 소유자가 아니면 403, 없는 이벤트 404, 잘못된 조건 400")
    void eventOrdersRejected() throws Exception {
        mockMvc.perform(get("/api/v1/events/{eventId}/orders", eventId))
            .andExpect(status().isUnauthorized());
        eventOrders(bearer, eventId, "")
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("STORE_ACCESS_DENIED"));
        eventOrders(sellerBearer, 999_999_999L, "")
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
        eventOrders(sellerBearer, eventId, "?size=101").andExpect(status().isBadRequest());
        eventOrders(sellerBearer, eventId, "?status=UNKNOWN").andExpect(status().isBadRequest());
    }

    // ---- helpers ----

    private ResultActions eventOrders(String token, Long event, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/events/" + event + "/orders" + query)
            .header(HttpHeaders.AUTHORIZATION, token));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private Long lastInsertId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private Long insertEvent(LocalDateTime startAt, LocalDateTime endAt) {
        jdbc.update("""
            INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
            VALUES (?, '주문 이벤트', ?, ?, ?, ?)""",
            storeId, startAt, endAt, endAt.plusDays(1), endAt.plusDays(2));
        return lastInsertId();
    }

    private Long insertProduct(Long event, String name, long price, int limit, int stock) {
        jdbc.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, ?, ?, ?)",
            event, name, price, limit);
        Long id = lastInsertId();
        jdbc.update("""
            INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
            VALUES (?, ?, ?, 0, 0, 0)""", id, stock, stock);
        return id;
    }

    private static String item(Long productId, int quantity) {
        return "{\"productId\":%d,\"quantity\":%d}".formatted(productId, quantity);
    }

    private static String body(String... items) {
        return "{\"items\":[" + String.join(",", items) + "]}";
    }

    private ResultActions create(String key, String... items) throws Exception {
        return mockMvc.perform(post("/api/v1/events/{eventId}/orders", eventId)
            .header(HttpHeaders.AUTHORIZATION, bearer)
            .header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(items)));
    }

    private long createOrder(String... items) throws Exception {
        return createKeyedOrder("key-order", items);
    }

    private long createKeyedOrder(String key, String... items) throws Exception {
        return orderId(create(key, items).andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString());
    }

    private ResultActions action(long orderId, String action) throws Exception {
        return mockMvc.perform(post("/api/v1/orders/{orderId}/" + action, orderId)
            .header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private static long orderId(String body) {
        return ((Number) JsonPath.read(body, "$.data.orderId")).longValue();
    }

    private int orderCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Integer.class, userId);
    }

    private void assertStock(Long productId, int available, int hold, int confirmed, int pending) {
        List<Integer> actual = jdbc.queryForObject("""
            SELECT available_stock, hold_stock, confirmed_stock, pending_stock, total_stock
            FROM inventories WHERE product_id = ?""",
            (rs, row) -> List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)), productId);
        assertThat(actual.subList(0, 4)).containsExactly(available, hold, confirmed, pending);
        assertThat(actual.get(4)).isEqualTo(available + hold + confirmed + pending);
    }

    private void assertNoQuotaRow(Long productId) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
            Integer.class, productId, userId)).isZero();
    }

    private void assertHeld(Long productId, int held) {
        assertQuota(productId, 0, held);
    }

    private void assertQuota(Long productId, int confirmed, int held) {
        List<Integer> actual = jdbc.queryForObject("""
            SELECT confirmed_quantity, held_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?""",
            (rs, row) -> List.of(rs.getInt(1), rs.getInt(2)), productId, userId);
        assertThat(actual).containsExactly(confirmed, held);
    }
}
