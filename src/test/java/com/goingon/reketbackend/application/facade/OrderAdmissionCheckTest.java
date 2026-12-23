package com.goingon.reketbackend.application.facade;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 주문 생성 입장 검사 (5.7 ③, #110). 실제 HTTP 주문 요청으로 확인한다 (12/23 합의 6).
 * <p>
 * 검사 시점에 트랜잭션이 없는지 보려고 테스트 클래스에 @Transactional을 붙이지 않는다(붙이면 테스트 트랜잭션이 보인다).
 * 그래서 데이터가 롤백되지 않으므로 테스트마다 새 사용자·이벤트·상품을 만들어 섞이지 않게 한다.
 */
@SpringBootTest(properties = "reket.admission.enabled=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class OrderAdmissionCheckTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private Clock clock;

    @MockitoSpyBean
    private AdmissionQueueStore queueStore;

    @MockitoSpyBean
    private AdmissionService admissionService;

    private Long userId;
    private String bearer;
    private Long eventId;
    private Long productId;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User seller = User.create("seller-" + suffix + "@reket.com", "{bcrypt}hashed", "판매자", "010-1111-1111");
        User buyer = User.create("buyer-" + suffix + "@reket.com", "{bcrypt}hashed", "구매자", "010-2222-2222");
        userMapper.insert(seller);
        userMapper.insert(buyer);
        userId = buyer.getUserId();
        bearer = "Bearer " + jwtProvider.createAccessToken(userId);

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '대기열 주문 상점', '02-123-4567', '123-45-67890')""", seller.getUserId(), categoryId);
        // 트랜잭션이 없어 LAST_INSERT_ID()가 다른 커넥션에서 읽힐 수 있으므로 방금 만든 행을 고유 조건으로 찾는다
        Long storeId = jdbcTemplate.queryForObject("SELECT store_id FROM stores WHERE user_id = ?", Long.class,
                seller.getUserId());
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '대기열 주문 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusHours(1), now.plusHours(2), now.plusHours(3), now.plusHours(4));
        eventId = jdbcTemplate.queryForObject("SELECT event_id FROM sale_events WHERE store_id = ?", Long.class, storeId);
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '모찌', 3000, 5)",
                eventId);
        productId = jdbcTemplate.queryForObject("SELECT product_id FROM products WHERE event_id = ?", Long.class, eventId);
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, 10, 10, 0, 0, 0)""", productId);
    }

    @Test
    @DisplayName("줄을 서지 않고 주문하면 403 ADMISSION_REQUIRED이고 주문을 만들지 않는다")
    void rejectsWithoutAdmission() throws Exception {
        order("no-admission").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMISSION_REQUIRED"));

        assertThat(orderCount()).isZero();
    }

    @Test
    @DisplayName("줄을 서서 입장한 뒤 주문하면 201로 주문이 만들어진다")
    void createsAfterAdmission() throws Exception {
        enterQueue().andExpect(jsonPath("$.data.status").value("ADMITTED"));   // 빈자리가 있어 바로 입장

        order("admitted").andExpect(status().isCreated());

        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("입장 만료 시각이 지나면 403 ADMISSION_REQUIRED")
    void rejectsAfterAdmissionExpired() throws Exception {
        enterQueue();
        expireAdmission();

        order("expired").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMISSION_REQUIRED"));
        assertThat(orderCount()).isZero();
    }

    @Test
    @DisplayName("같은 Idempotency-Key 재요청도 입장 확인을 먼저 해서, 입장이 만료됐으면 403 (프론트는 내 주문에서 생성 여부 확인)")
    void idempotentRetryAfterExpiryIsRejected() throws Exception {
        enterQueue();
        order("retry-key").andExpect(status().isCreated());
        expireAdmission();

        order("retry-key").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ADMISSION_REQUIRED"));
        assertThat(orderCount()).isEqualTo(1);   // 첫 주문은 그대로 있다
    }

    @Test
    @DisplayName("Redis로 입장을 확인하지 못하면 주문을 막고 503 SERVICE_UNAVAILABLE (fail-closed)")
    void redisFailureIsServiceUnavailable() throws Exception {
        willThrow(new RedisConnectionFailureException("Redis 연결 실패"))
                .given(queueStore).isAdmitted(eq(eventId), eq(userId), anyLong());

        order("redis-down").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        assertThat(orderCount()).isZero();
    }

    @Test
    @DisplayName("입장 확인은 주문 트랜잭션 전에 한다 (확인하는 동안 트랜잭션·DB 커넥션이 없다)")
    void validatesBeforeTransaction() throws Exception {
        AtomicBoolean transactionActive = new AtomicBoolean(true);
        willAnswer(invocation -> {
            transactionActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).given(admissionService).validateAdmission(eventId, userId);
        enterQueue();

        order("no-tx").andExpect(status().isCreated());

        assertThat(transactionActive).isFalse();
    }

    private ResultActions enterQueue() throws Exception {
        return mockMvc.perform(post("/api/v1/events/{eventId}/queue", eventId)
                .header(HttpHeaders.AUTHORIZATION, bearer));
    }

    private ResultActions order(String idempotencyKey) throws Exception {
        return mockMvc.perform(post("/api/v1/events/{eventId}/orders", eventId)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .header("Idempotency-Key", idempotencyKey + "-" + eventId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\":[{\"productId\":%d,\"quantity\":1}]}".formatted(productId)));
    }

    private void expireAdmission() {
        long past = clock.instant().toEpochMilli() - 1;
        redisTemplate.opsForZSet().add("admission:{" + eventId + "}:active", userId.toString(), past);
    }

    private long orderCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Long.class, userId);
    }
}
