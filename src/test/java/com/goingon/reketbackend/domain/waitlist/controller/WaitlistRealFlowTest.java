package com.goingon.reketbackend.domain.waitlist.controller;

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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 대기열 API를 A의 실제 재고·한도 구현(InventoryService, QuotaService)과 함께 끝까지 실행한다. (mock 없음)
 * 재고 순번(next_waitlist_sequence)과 사용자별 한도(waiting_quantity)가 실제 DB에서 바뀌는지 확인한다.
 * 동시성 검증(5.4.9)은 별도 작업.
 * 각 테스트는 @Transactional로 끝나면 롤백된다. (MockMvc가 같은 스레드라 MANDATORY 메서드도 이 트랜잭션에 참여)
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class WaitlistRealFlowTest {

    private static final int PURCHASE_LIMIT = 5;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private Long userId;
    private String bearer;
    private Long productId;
    private Long eventId;

    @BeforeEach
    void setUp() {
        User buyer = User.create("real-flow@reket.com", "{bcrypt}hashed", "구매자", "010-1111-1111");
        User seller = User.create("real-seller@reket.com", "{bcrypt}hashed", "판매자", "010-2222-2222");
        userMapper.insert(buyer);
        userMapper.insert(seller);
        userId = buyer.getUserId();
        bearer = "Bearer " + jwtProvider.createAccessToken(userId);

        jdbcTemplate.update("INSERT INTO categories (name) VALUES ('대기열 실연동 카테고리')");
        Long categoryId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '모찌 상점', '02-123-4567', '123-45-67890')""", seller.getUserId(), categoryId);
        Long storeId = lastInsertId();
        // 판매 중인 이벤트. 날짜를 고정하면 실행 날짜에 따라 판매 기간 검증에 걸리므로 현재 시각 기준으로 만든다
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '모찌 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '블루베리 모찌', 3000, ?)",
                eventId, PURCHASE_LIMIT);
        productId = lastInsertId();

        // 품절 상태: 전량 판매 확정 (total = available + hold + confirmed + pending)
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, 10, 0, 0, 10, 0)""", productId);
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private ResultActions apply(String idempotencyKey, int quantity) throws Exception {
        return mockMvc.perform(post("/api/v1/waitlists")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":%d,\"quantity\":%d}".formatted(productId, quantity)));
    }

    private Long applyAndGetId(String idempotencyKey, int quantity) throws Exception {
        String body = apply(idempotencyKey, quantity)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.waitlistId")).longValue();
    }

    private Long nextSequence() {
        return jdbcTemplate.queryForObject(
                "SELECT next_waitlist_sequence FROM inventories WHERE product_id = ?", Long.class, productId);
    }

    private Integer waitingQuantity() {
        return jdbcTemplate.queryForObject(
                "SELECT waiting_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
                Integer.class, productId, userId);
    }

    @Test
    @DisplayName("대기 신청하면 실제 재고 순번이 발급되고 한도의 대기 수량이 늘어난다")
    void applyUpdatesSequenceAndQuota() throws Exception {
        apply("key-1", 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.queueSequence").value(1));

        assertThat(nextSequence()).isEqualTo(2L);
        assertThat(waitingQuantity()).isEqualTo(3);
    }

    @Test
    @DisplayName("같은 Idempotency-Key 재요청은 순번·한도를 다시 바꾸지 않는다")
    void replayDoesNotChangeQuota() throws Exception {
        Long first = applyAndGetId("key-1", 3);

        apply("key-1", 3)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waitlistId").value(first));

        assertThat(nextSequence()).isEqualTo(2L);
        assertThat(waitingQuantity()).isEqualTo(3);
    }

    @Test
    @DisplayName("구매 한도(5)를 넘기면 409 PURCHASE_LIMIT_EXCEEDED이고 순번·한도가 그대로다")
    void purchaseLimitExceeded() throws Exception {
        applyAndGetId("key-1", 3);

        apply("key-2", 3)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_LIMIT_EXCEEDED"));

        assertThat(nextSequence()).isEqualTo(2L);
        assertThat(waitingQuantity()).isEqualTo(3);
    }

    @Test
    @DisplayName("구매 가능 재고가 충분하면 409 STOCK_AVAILABLE_FOR_PURCHASE이고 한도 행을 만들지 않는다")
    void stockAvailable() throws Exception {
        jdbcTemplate.update(
                "UPDATE inventories SET available_stock = 5, confirmed_stock = 5 WHERE product_id = ?", productId);

        apply("key-1", 3)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STOCK_AVAILABLE_FOR_PURCHASE"));

        Integer quotaRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_product_quotas WHERE product_id = ?", Integer.class, productId);
        assertThat(quotaRows).isZero();
    }

    @Test
    @DisplayName("삭제된 상품에 신청하면 한도 초과가 아니라 404 PRODUCT_NOT_FOUND")
    void deletedProduct() throws Exception {
        jdbcTemplate.update("UPDATE products SET is_deleted = TRUE WHERE product_id = ?", productId);

        apply("key-1", 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    @DisplayName("수량을 줄이면 줄인 만큼, 취소하면 남은 만큼 실제 한도가 복구된다")
    void decreaseAndCancelRestoreQuota() throws Exception {
        Long waitlistId = applyAndGetId("key-1", 4);
        assertThat(waitingQuantity()).isEqualTo(4);

        mockMvc.perform(patch("/api/v1/waitlists/" + waitlistId)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":1}"))
                .andExpect(status().isOk());
        assertThat(waitingQuantity()).isEqualTo(1);

        mockMvc.perform(delete("/api/v1/waitlists/" + waitlistId).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
        assertThat(waitingQuantity()).isZero();

        // 한도가 복구됐으므로 다시 5개까지 신청할 수 있다
        apply("key-2", PURCHASE_LIMIT).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("순번 UNIQUE 위반은 멱등 키 충돌(409)이 아니라 500 INTERNAL_SERVER_ERROR로 응답한다")
    void duplicateSequenceIsInternalError() throws Exception {
        // 다음에 발급될 순번을 다른 행이 이미 쓰고 있는 정합성 깨진 상태를 만든다
        insertWaitlistRow(nextSequence(), "other-key");

        apply("seq-dup", 2)
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
    }

    @Test
    @DisplayName("실제 MySQL의 UNIQUE 위반 메시지에 제약 이름이 담겨 원인을 구분할 수 있다")
    void duplicateKeyMessageContainsConstraintName() {
        insertWaitlistRow(1L, "dup-key");

        assertThatThrownBy(() -> insertWaitlistRow(2L, "dup-key"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uk_waitlists_idempotency");
        assertThatThrownBy(() -> insertWaitlistRow(1L, "another-key"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uk_waitlists_sequence");
    }

    private void insertWaitlistRow(Long queueSequence, String idempotencyKey) {
        jdbcTemplate.update("""
                INSERT INTO waitlists (user_id, product_id, queue_sequence, requested_quantity, remaining_quantity, idempotency_key)
                VALUES (?, ?, ?, 1, 1, ?)""", userId, productId, queueSequence, idempotencyKey);
    }

    @Test
    @DisplayName("판매 시작 전이면 409 SALE_NOT_STARTED이고 한도 행·순번을 만들지 않는다")
    void saleNotStarted() throws Exception {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("UPDATE sale_events SET start_at = ? WHERE event_id = ?", now.plusHours(1), eventId);

        apply("before-start", 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALE_NOT_STARTED"));

        assertThat(nextSequence()).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM user_product_quotas WHERE product_id = ?", Integer.class, productId)).isZero();
    }

    @Test
    @DisplayName("판매 종료 후면 409 SALE_ENDED, 종료 전에 신청한 대기의 같은 키 재요청은 200으로 재응답한다")
    void saleEnded() throws Exception {
        applyAndGetId("before-end", 2);
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("UPDATE sale_events SET start_at = ?, end_at = ? WHERE event_id = ?",
                now.minusDays(9), now.minusMinutes(1), eventId);

        apply("after-end", 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALE_ENDED"));
        apply("before-end", 2).andExpect(status().isOk());

        assertThat(nextSequence()).isEqualTo(2L);
        assertThat(waitingQuantity()).isEqualTo(2);
    }
}
