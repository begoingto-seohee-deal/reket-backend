package com.goingon.reketbackend.domain.user.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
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

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 회원 탈퇴 실제 흐름 (4.1.7): 가입 → 두 기기 로그인 → 탈퇴 → 모든 기기 토큰·로그인·재발급 차단.
 * DB는 @Transactional로 롤백한다. Redis 키(Refresh·사용자 블랙리스트)는 테스트마다 다른 사용자라 서로 영향이 없다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class UserWithdrawFlowTest {

    private static final String PASSWORD = "Passw0rd!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String email;
    private Long userId;

    @BeforeEach
    void setUp() throws Exception {
        email = "bye-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com";
        String body = mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(email)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        userId = ((Number) JsonPath.read(body, "$.data.userId")).longValue();
    }

    @Test
    @DisplayName("탈퇴하면 이 기기·다른 기기 Access 토큰 모두 401, 로그인·재발급 불가, 같은 이메일 재가입은 409")
    void withdrawBlocksEverything() throws Exception {
        Tokens deviceA = login();
        Tokens deviceB = login();

        withdraw(deviceA.access(), PASSWORD, deviceA.refresh())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        assertThat(jdbcTemplate.queryForObject("SELECT is_deleted FROM users WHERE user_id = ?", Boolean.class, userId))
                .isTrue();
        // 이 기기, 다른 기기 Access 토큰 모두 즉시 거절
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, deviceA.access()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/v1/orders").header(HttpHeaders.AUTHORIZATION, deviceB.access()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        // 로그인, 두 기기 Refresh 재발급 모두 거절
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody()))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        reissue(deviceA.refresh()).andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        reissue(deviceB.refresh()).andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        // 같은 이메일로 재가입 불가 (기존 동작)
        mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content(signupBody(email)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @Test
    @DisplayName("비밀번호가 틀리면 400 PASSWORD_MISMATCH이고 탈퇴되지 않으며 토큰도 그대로 쓸 수 있다. 비밀번호가 없으면 400")
    void wrongPassword() throws Exception {
        Tokens tokens = login();

        withdraw(tokens.access(), "Wrong123!", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("PASSWORD_MISMATCH"));
        withdraw(tokens.access(), "", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, tokens.access()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("삭제 안 된 상점이 있으면 409 WITHDRAWAL_STORE_EXISTS이고 탈퇴되지 않는다")
    void storeBlocks() throws Exception {
        Tokens tokens = login();
        insertStore(userId, false);

        withdraw(tokens.access(), PASSWORD, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WITHDRAWAL_STORE_EXISTS"));
        assertNotDeleted();
    }

    @Test
    @DisplayName("삭제한 상점만 있으면 탈퇴된다")
    void deletedStoreDoesNotBlock() throws Exception {
        Tokens tokens = login();
        insertStore(userId, true);

        withdraw(tokens.access(), PASSWORD, null).andExpect(status().isOk());
    }

    @Test
    @DisplayName("진행 중(ACTIVE) 대기가 있으면 409 WITHDRAWAL_ACTIVE_WAITLIST")
    void activeWaitlistBlocks() throws Exception {
        Tokens tokens = login();
        insertWaitlist("ACTIVE", 1);

        withdraw(tokens.access(), PASSWORD, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WITHDRAWAL_ACTIVE_WAITLIST"));
        assertNotDeleted();
    }

    @Test
    @DisplayName("전량 배정되어 대기가 ACTIVE·미배정 0이고 배정을 확정하지 않았으면, 대기가 아니라 배정 409로 안내한다 (PR #79 리뷰)")
    void reservedAllocationBlocks() throws Exception {
        Tokens tokens = login();
        // 전량 배정된 대기는 확정 전까지 ACTIVE·미배정 0이다. 이 대기는 취소할 수 없으므로(NO_REMAINING_QUANTITY)
        // "대기를 취소하라"가 아니라 "배정을 확정하거나 거절하라"로 안내해야 한다.
        Long waitlistId = insertWaitlist("ACTIVE", 0);
        LocalDateTime now = LocalDateTime.of(2026, 12, 23, 10, 0);
        jdbcTemplate.update("""
                INSERT INTO stock_allocations (waitlist_id, quantity, status, allocated_at, expires_at)
                VALUES (?, 1, 'RESERVED', ?, ?)""", waitlistId, now, now.plusHours(3));

        withdraw(tokens.access(), PASSWORD, null)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WITHDRAWAL_RESERVED_ALLOCATION"));
        assertNotDeleted();
    }

    // ---- 도구 ----

    private record Tokens(String access, String refresh) {
    }

    private Tokens login() throws Exception {
        String body = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new Tokens("Bearer " + JsonPath.read(body, "$.data.accessToken"), JsonPath.read(body, "$.data.refreshToken"));
    }

    private ResultActions withdraw(String bearer, String password, String refreshToken) throws Exception {
        String refresh = refreshToken == null ? "null" : "\"" + refreshToken + "\"";
        return mockMvc.perform(delete("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"%s\",\"refreshToken\":%s}".formatted(password, refresh)));
    }

    private ResultActions reissue(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/reissue").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"%s\"}".formatted(refreshToken)))
                .andExpect(status().isUnauthorized());
    }

    private String loginBody() {
        return "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD);
    }

    private static String signupBody(String email) {
        return "{\"email\":\"%s\",\"password\":\"%s\",\"name\":\"탈퇴\",\"phoneNumber\":\"010-1234-5678\"}"
                .formatted(email, PASSWORD);
    }

    private void assertNotDeleted() {
        assertThat(jdbcTemplate.queryForObject("SELECT is_deleted FROM users WHERE user_id = ?", Boolean.class, userId))
                .isFalse();
    }

    private Long insertStore(Long ownerId, boolean deleted) {
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number, is_deleted)
                VALUES (?, ?, '탈퇴 상점', '02-123-4567', '123-45-67890', ?)""", ownerId, categoryId, deleted);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    /** 다른 판매자의 상품에 이 사용자의 대기를 넣는다 */
    private Long insertWaitlist(String status, int remaining) {
        jdbcTemplate.update("""
                INSERT INTO users (email, password, name, phone_number)
                VALUES (?, '{bcrypt}hashed', '판매자', '010-0000-0000')""", "seller-" + email);
        Long sellerId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        Long storeId = insertStore(sellerId, false);
        LocalDateTime now = LocalDateTime.of(2026, 12, 23, 10, 0);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '탈퇴 이벤트', ?, ?, ?, ?)""", storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        Long eventId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '탈퇴 모찌', 3000, 5)", eventId);
        Long productId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbcTemplate.update("""
                INSERT INTO waitlists (user_id, product_id, queue_sequence, requested_quantity, remaining_quantity, status, idempotency_key)
                VALUES (?, ?, 1, 1, ?, ?, 'bye')""", userId, productId, remaining, status);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
