package com.goingon.reketbackend.domain.ai.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.ai.client.AiTextClient;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 판매 분석 API 통합 테스트. 집계는 실제 MySQL에서 확인하고 외부 AI만 가짜로 바꾼다.
 * AiControllerTest와 설정을 맞춰 같은 테스트 환경(컨테이너)을 함께 쓴다.
 */
@SpringBootTest(properties = "reket.ai.daily-limit=2")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AiAnalysisControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private AiTextClient aiTextClient;

    private String ownerBearer;
    private String otherBearer;
    private Long buyerId;
    private Long eventId;

    @BeforeEach
    void setUp() {
        Long ownerId = createUser("analysis-owner");
        ownerBearer = bearerOf(ownerId);
        otherBearer = bearerOf(createUser("analysis-other"));
        buyerId = createUser("analysis-buyer");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        Long storeId = insert("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '분석 상점', '02-123-4567', '123-45-67890')""", ownerId, categoryId);
        LocalDateTime now = LocalDateTime.now();
        eventId = insert("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '모찌 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusHours(1), now.plusDays(1), now.plusDays(1), now.plusDays(2));
        given(aiTextClient.generate(anyString(), anyString())).willReturn("딸기 모찌가 가장 잘 팔렸어요.");
    }

    @Test
    @DisplayName("주문과 대기가 여러 건이어도 부풀리지 않고 상품별로 집계해 AI에 전달한다")
    void sendsAggregatedSales() throws Exception {
        Long strawberry = createProduct("딸기 모찌", 3000, 10, 3, 1, 6, 0);
        createProduct("말차 모찌", 2500, 8, 8, 0, 0, 0);
        order(strawberry, "CONFIRMED", 2, 3000, 60);
        order(strawberry, "CONFIRMED", 4, 3000, 60);
        order(strawberry, "CANCELLED", 1, 3000, 60);
        order(strawberry, "EXPIRED", 2, 3000, -60);
        order(strawberry, "RESERVED", 1, 3000, 60);
        order(strawberry, "RESERVED", 3, 3000, -1); // 만료 처리 전이지만 시각이 지났다
        Long secondBuyerId = createUser("analysis-buyer2");
        waitlist(buyerId, strawberry, 1, 2, "ACTIVE");
        waitlist(buyerId, strawberry, 2, 3, "ACTIVE"); // 같은 사람의 추가 신청은 1명으로 센다
        waitlist(secondBuyerId, strawberry, 3, 1, "ACTIVE");
        waitlist(createUser("analysis-buyer3"), strawberry, 4, 5, "CANCELLED");

        request(ownerBearer, eventId, "어떤 상품이 잘 팔렸어?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.analysis").value("딸기 모찌가 가장 잘 팔렸어요."));

        String input = capturedInput();
        assertThat(input).contains(
                "상태: 판매 중",
                "딸기 모찌: 가격 3,000원, 총 재고 10개, 판매 확정 6개(판매율 60%), 판매 금액 18,000원, 남은 재고 3개, "
                        + "확정 대기 1개, 배정 보류 0개, 취소 1개, 시간 초과 5개, 대기 2명 6개",
                "말차 모찌: 가격 2,500원, 총 재고 8개, 판매 확정 0개(판매율 0%), 판매 금액 0원",
                "전체: 총 재고 18개, 판매 확정 6개(판매율 33%), 판매 금액 18,000원",
                "<질문>어떤 상품이 잘 팔렸어?</질문>");
        assertThat(input).doesNotContain("analysis-buyer", "010-1234-5678");
    }

    @Test
    @DisplayName("다른 판매자의 이벤트면 403이고 AI를 부르지 않는다")
    void rejectsOtherSeller() throws Exception {
        createProduct("딸기 모찌", 3000, 10, 10, 0, 0, 0);

        request(otherBearer, eventId, "잘 팔렸어?")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STORE_ACCESS_DENIED"));
        verify(aiTextClient, never()).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("로그인하지 않으면 401, 없는 이벤트면 404, 빈 질문과 200자를 넘는 질문은 400이다")
    void rejectsInvalidRequest() throws Exception {
        mockMvc.perform(post(url(eventId)).contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"질문\"}"))
                .andExpect(status().isUnauthorized());
        request(ownerBearer, 999_999_999L, "질문").andExpect(status().isNotFound());
        request(ownerBearer, eventId, " ").andExpect(status().isBadRequest());
        request(ownerBearer, eventId, "가".repeat(201)).andExpect(status().isBadRequest());
        verify(aiTextClient, never()).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("상품이 없으면 AI를 부르지 않고 안내한다")
    void explainsWhenNoProduct() throws Exception {
        request(ownerBearer, eventId, "잘 팔렸어?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.analysis").isNotEmpty());
        verify(aiTextClient, never()).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("하루 한도를 넘기면 429이다")
    void limitsDailyUsage() throws Exception {
        createProduct("딸기 모찌", 3000, 10, 10, 0, 0, 0);
        request(ownerBearer, eventId, "질문 1").andExpect(status().isOk());
        request(ownerBearer, eventId, "질문 2").andExpect(status().isOk());
        request(ownerBearer, eventId, "질문 3")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_DAILY_LIMIT_EXCEEDED"));
    }

    private String capturedInput() {
        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(aiTextClient).generate(anyString(), input.capture());
        return input.getValue();
    }

    private ResultActions request(String bearer, Long targetEventId, String question) throws Exception {
        return mockMvc.perform(post(url(targetEventId)).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"" + question + "\"}"));
    }

    private String url(Long targetEventId) {
        return "/api/v1/events/" + targetEventId + "/ai/analysis";
    }

    private Long createProduct(String name, long price, int total, int available, int hold, int confirmed, int pending) {
        Long productId = insert("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, ?, ?, 10)",
                eventId, name, price);
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, ?, ?, ?, ?)""", productId, total, available, hold, confirmed, pending);
        return productId;
    }

    private void order(Long productId, String status, int quantity, long unitPrice, int expiresInMinutes) {
        LocalDateTime now = LocalDateTime.now();
        Long orderId = insert("""
                INSERT INTO orders (user_id, event_id, order_type, status, total_price, reserved_at, expires_at, idempotency_key)
                VALUES (?, ?, 'FIRST_COME', ?, ?, ?, ?, ?)""",
                buyerId, eventId, status, unitPrice * quantity, now.minusMinutes(90), now.plusMinutes(expiresInMinutes),
                UUID.randomUUID().toString());
        jdbcTemplate.update("""
                INSERT INTO order_items (order_id, product_id, product_name, quantity, unit_price)
                VALUES (?, ?, '상품', ?, ?)""", orderId, productId, quantity, unitPrice);
    }

    private void waitlist(Long userId, Long productId, long sequence, int quantity, String status) {
        jdbcTemplate.update("""
                INSERT INTO waitlists (user_id, product_id, queue_sequence, requested_quantity, remaining_quantity, status, idempotency_key)
                VALUES (?, ?, ?, ?, ?, ?, ?)""",
                userId, productId, sequence, quantity, quantity, status, UUID.randomUUID().toString());
    }

    private Long insert(String sql, Object... args) {
        jdbcTemplate.update(sql, args);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private Long createUser(String name) {
        User user = User.create(name + "@reket.com", "{bcrypt}hashed", name, "010-1234-5678");
        userMapper.insert(user);
        return user.getUserId();
    }

    private String bearerOf(Long targetUserId) {
        return "Bearer " + jwtProvider.createAccessToken(targetUserId);
    }
}
