package com.goingon.reketbackend.domain.waitlist.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.entity.Waitlist;
import com.goingon.reketbackend.domain.waitlist.entity.WaitlistStatus;
import com.goingon.reketbackend.domain.waitlist.mapper.WaitlistMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 대기열 API 통합 테스트. 대기 데이터는 실제 MySQL(Testcontainers)에 저장하고,
 * A의 재고·한도 Service는 구현 전이라 mock으로 대신한다. (동시성 검증 5.4.9는 A 구현 후 별도)
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class WaitlistControllerTest {

    private static final String WAITLISTS_URL = "/api/v1/waitlists";
    private static final String MY_WAITLISTS_URL = "/api/v1/users/me/waitlists";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private WaitlistMapper waitlistMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @MockitoBean
    private InventoryService inventoryService;

    @MockitoBean
    private QuotaService quotaService;

    private Long userId;
    private Long otherUserId;
    private String bearer;
    private String otherBearer;
    private Long productId;
    private final AtomicLong sequence = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        User user = User.create("buyer@reket.com", "{bcrypt}hashed", "구매자", "010-1111-1111");
        User other = User.create("other@reket.com", "{bcrypt}hashed", "다른사람", "010-2222-2222");
        User seller = User.create("seller@reket.com", "{bcrypt}hashed", "판매자", "010-3333-3333");
        userMapper.insert(user);
        userMapper.insert(other);
        userMapper.insert(seller);
        userId = user.getUserId();
        otherUserId = other.getUserId();
        bearer = "Bearer " + jwtProvider.createAccessToken(userId);
        otherBearer = "Bearer " + jwtProvider.createAccessToken(otherUserId);
        productId = insertProduct(seller.getUserId());

        // 기본: 품절 상태, 순번은 1부터 증가
        given(inventoryService.lockByProductId(productId)).willReturn(new StockSnapshot(0, 0));
        given(inventoryService.issueWaitlistSequence(productId)).willAnswer(invocation -> sequence.getAndIncrement());
    }

    /**
     * waitlists.product_id FK를 위해 카테고리 → 상점 → 이벤트 → 상품을 SQL로 만든다.
     */
    private Long insertProduct(Long sellerId) {
        jdbcTemplate.update("INSERT INTO categories (name) VALUES ('대기열 테스트 카테고리')");
        Long categoryId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '모찌 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        Long storeId = lastInsertId();
        // 판매 중인 이벤트. 날짜를 고정하면 실행 날짜에 따라 판매 기간 검증에 걸리므로 현재 시각 기준으로 만든다
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '모찌 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        Long eventId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO products (event_id, name, price, purchase_limit)
                VALUES (?, '블루베리 모찌', 3000, 5)""", eventId);
        return lastInsertId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private ResultActions apply(String token, String idempotencyKey, Long productId, int quantity) throws Exception {
        var request = post(WAITLISTS_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":%d,\"quantity\":%d}".formatted(productId, quantity));
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, token);
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return mockMvc.perform(request);
    }

    private Long applyAndGetId(String token, String idempotencyKey, int quantity) throws Exception {
        String body = apply(token, idempotencyKey, productId, quantity)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.data.waitlistId")).longValue();
    }

    @Test
    @DisplayName("대기 신청하면 201과 순번을 돌려주고 ACTIVE로 저장하며 한도에 반영한다")
    void applyWaitlist() throws Exception {
        apply(bearer, "key-1", productId, 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.waitlistId").isNumber())
                .andExpect(jsonPath("$.data.productId").value(productId))
                .andExpect(jsonPath("$.data.queueSequence").value(1))
                .andExpect(jsonPath("$.data.requestedQuantity").value(3))
                .andExpect(jsonPath("$.data.remainingQuantity").value(3))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty());

        verify(quotaService).lockOrCreate(productId, userId);
        verify(quotaService).addWaiting(productId, userId, 3);
    }

    @Test
    @DisplayName("같은 Idempotency-Key로 다시 보내면 200으로 같은 신청을 돌려주고 새로 만들지 않는다")
    void replaySameKey() throws Exception {
        Long waitlistId = applyAndGetId(bearer, "key-1", 3);

        apply(bearer, "key-1", productId, 3)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.waitlistId").value(waitlistId));

        verify(quotaService).addWaiting(productId, userId, 3); // 한 번만
        assertThat(waitlistMapper.countByUserId(userId, null)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 Idempotency-Key로 다른 내용을 보내면 409 IDEMPOTENCY_KEY_CONFLICT")
    void sameKeyDifferentRequest() throws Exception {
        applyAndGetId(bearer, "key-1", 3);

        apply(bearer, "key-1", productId, 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_CONFLICT"));
    }

    @Test
    @DisplayName("다른 사용자는 같은 Idempotency-Key 값을 써도 별개 신청이다")
    void sameKeyOtherUser() throws Exception {
        applyAndGetId(bearer, "key-1", 3);

        apply(otherBearer, "key-1", productId, 3)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.queueSequence").value(2));
    }

    @Test
    @DisplayName("추가 수량은 새 신청으로 등록되어 마지막 순번을 받는다 (5.4.7)")
    void additionalQuantityGetsLastSequence() throws Exception {
        applyAndGetId(bearer, "key-1", 2);
        applyAndGetId(otherBearer, "key-2", 1);

        apply(bearer, "key-3", productId, 1)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.queueSequence").value(3));
    }

    @Test
    @DisplayName("Idempotency-Key가 없거나 100자를 넘으면 400 IDEMPOTENCY_KEY_REQUIRED")
    void idempotencyKeyRequired() throws Exception {
        apply(bearer, null, productId, 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        apply(bearer, " ", productId, 1)
                .andExpect(status().isBadRequest());
        apply(bearer, "k".repeat(101), productId, 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));

        verify(inventoryService, never()).lockByProductId(anyLong());
    }

    @Test
    @DisplayName("토큰 없이 신청하면 401 UNAUTHORIZED")
    void applyWithoutToken() throws Exception {
        apply(null, "key-1", productId, 1)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("신청 수량이 1보다 작으면 400 INVALID_INPUT")
    void invalidQuantity() throws Exception {
        apply(bearer, "key-1", productId, 0)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("구매 가능 재고로 신청 수량을 채울 수 있으면 409 STOCK_AVAILABLE_FOR_PURCHASE이고 저장하지 않는다")
    void stockAvailable() throws Exception {
        given(inventoryService.lockByProductId(productId)).willReturn(new StockSnapshot(3, 0));

        apply(bearer, "key-1", productId, 3)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STOCK_AVAILABLE_FOR_PURCHASE"));

        assertThat(waitlistMapper.countByUserId(userId, null)).isZero();
    }

    @Test
    @DisplayName("한도 초과면 409 PURCHASE_LIMIT_EXCEEDED이고 저장하지 않는다")
    void purchaseLimitExceeded() throws Exception {
        willThrow(new BusinessException(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED))
                .given(quotaService).addWaiting(productId, userId, 6);

        apply(bearer, "key-1", productId, 6)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_LIMIT_EXCEEDED"));

        assertThat(waitlistMapper.countByUserId(userId, null)).isZero();
        verify(inventoryService, never()).issueWaitlistSequence(anyLong());
    }

    @Test
    @DisplayName("내 대기 목록은 본인 것만 최신순 페이지로 돌려주고 상태로 거를 수 있다")
    void myWaitlists() throws Exception {
        applyAndGetId(bearer, "key-1", 1);
        Long second = applyAndGetId(bearer, "key-2", 2);
        Long third = applyAndGetId(bearer, "key-3", 3);
        applyAndGetId(otherBearer, "key-4", 1);
        waitlistMapper.cancel(second, 2);

        mockMvc.perform(get(MY_WAITLISTS_URL).header(HttpHeaders.AUTHORIZATION, bearer)
                        .param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content", hasSize(2)))
                .andExpect(jsonPath("$.data.content[0].waitlistId").value(third))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.hasNext").value(true));

        mockMvc.perform(get(MY_WAITLISTS_URL).header(HttpHeaders.AUTHORIZATION, bearer)
                        .param("status", "CANCELLED"))
                .andExpect(jsonPath("$.data.content[*].waitlistId").value(contains(second.intValue())))
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mockMvc.perform(get(MY_WAITLISTS_URL).header(HttpHeaders.AUTHORIZATION, bearer).param("size", "101"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("상세 조회는 현재 대기 순번을 주고, 앞 사람이 취소하면 순번이 당겨진다")
    void currentRank() throws Exception {
        Long first = applyAndGetId(otherBearer, "key-1", 1);
        applyAndGetId(otherBearer, "key-2", 1);
        Long mine = applyAndGetId(bearer, "key-3", 1);

        mockMvc.perform(get(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.queueSequence").value(3))
                .andExpect(jsonPath("$.data.currentRank").value(3));

        waitlistMapper.cancel(first, 1);

        mockMvc.perform(get(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(jsonPath("$.data.queueSequence").value(3))
                .andExpect(jsonPath("$.data.currentRank").value(2));
    }

    @Test
    @DisplayName("내 대기 목록도 항목마다 현재 순번을 주고, 앞 사람이 취소하면 당겨진다. 목록 값과 상세 값이 같다")
    void myWaitlistsCurrentRank() throws Exception {
        Long first = applyAndGetId(otherBearer, "key-1", 1);
        applyAndGetId(otherBearer, "key-2", 1);
        Long mine = applyAndGetId(bearer, "key-3", 1);
        Long mineLater = applyAndGetId(bearer, "key-4", 1);

        Map<Long, Object> ranks = myWaitlistRanks();
        assertThat(ranks).containsEntry(mine, 3).containsEntry(mineLater, 4);
        assertSameAsDetail(ranks);

        waitlistMapper.cancel(first, 1);

        ranks = myWaitlistRanks();
        assertThat(ranks).containsEntry(mine, 2).containsEntry(mineLater, 3);
        assertSameAsDetail(ranks);
    }

    @Test
    @DisplayName("내 대기 목록에서 완료·취소·마감·미배정 0인 대기는 순번이 null이고, 그런 대기는 앞 순번으로 세지 않는다")
    void myWaitlistsCurrentRankNullWhenNotWaiting() throws Exception {
        Long completed = applyAndGetId(bearer, "key-1", 1);
        Long cancelled = applyAndGetId(bearer, "key-2", 1);
        Long closed = applyAndGetId(bearer, "key-3", 1);
        Long fullyAllocated = applyAndGetId(bearer, "key-4", 1);
        Long waiting = applyAndGetId(bearer, "key-5", 1);
        jdbcTemplate.update("UPDATE waitlists SET status = 'COMPLETED', remaining_quantity = 0 WHERE waitlist_id = ?", completed);
        waitlistMapper.cancel(cancelled, 1);
        jdbcTemplate.update("UPDATE waitlists SET status = 'CLOSED', remaining_quantity = 0 WHERE waitlist_id = ?", closed);
        jdbcTemplate.update("UPDATE waitlists SET remaining_quantity = 0 WHERE waitlist_id = ?", fullyAllocated);

        Map<Long, Object> ranks = myWaitlistRanks();

        assertThat(ranks.get(completed)).isNull();
        assertThat(ranks.get(cancelled)).isNull();
        assertThat(ranks.get(closed)).isNull();
        assertThat(ranks.get(fullyAllocated)).isNull();   // ACTIVE지만 미배정 수량 0
        assertThat(ranks.get(waiting)).isEqualTo(1);       // 앞의 네 건은 기다리는 중이 아니라 세지 않는다
        assertSameAsDetail(ranks);
    }

    /** 내 대기 목록 첫 페이지의 waitlistId → currentRank */
    private Map<Long, Object> myWaitlistRanks() throws Exception {
        String body = mockMvc.perform(get(MY_WAITLISTS_URL).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> content = JsonPath.read(body, "$.data.content");
        Map<Long, Object> ranks = new HashMap<>();
        for (Map<String, Object> item : content) {
            ranks.put(((Number) item.get("waitlistId")).longValue(), item.get("currentRank"));
        }
        return ranks;
    }

    /** 목록의 currentRank가 상세 조회 값과 같은지 */
    private void assertSameAsDetail(Map<Long, Object> ranks) throws Exception {
        for (Map.Entry<Long, Object> entry : ranks.entrySet()) {
            String body = mockMvc.perform(get(WAITLISTS_URL + "/" + entry.getKey()).header(HttpHeaders.AUTHORIZATION, bearer))
                    .andReturn().getResponse().getContentAsString();
            Object detailRank = JsonPath.read(body, "$.data.currentRank");
            assertThat(entry.getValue()).as("waitlist %d", entry.getKey()).isEqualTo(detailRank);
        }
    }

    @Test
    @DisplayName("남의 대기를 조회·수정·취소하면 403, 없는 대기는 404")
    void accessControl() throws Exception {
        Long mine = applyAndGetId(bearer, "key-1", 3);

        mockMvc.perform(get(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WAITLIST_ACCESS_DENIED"));
        mockMvc.perform(patch(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, otherBearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(WAITLISTS_URL + "/" + Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAITLIST_NOT_FOUND"));

        verify(quotaService, never()).releaseWaiting(productId, otherUserId, 1);
        assertThat(waitlistMapper.findById(mine).orElseThrow().getRemainingQuantity()).isEqualTo(3);
    }

    @Test
    @DisplayName("미배정 수량을 줄이면 순번은 그대로이고 줄인 만큼 한도를 복구한다 (5.4.6)")
    void decreaseQuantity() throws Exception {
        Long mine = applyAndGetId(bearer, "key-1", 5);

        mockMvc.perform(patch(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.remainingQuantity").value(2))
                .andExpect(jsonPath("$.data.requestedQuantity").value(5))
                .andExpect(jsonPath("$.data.queueSequence").value(1));

        verify(quotaService).releaseWaiting(productId, userId, 3);
        Waitlist saved = waitlistMapper.findById(mine).orElseThrow();
        assertThat(saved.getRemainingQuantity()).isEqualTo(2);
        assertThat(saved.getQueueSequence()).isEqualTo(1L);
    }

    @Test
    @DisplayName("현재 미배정 수량 이상으로 바꾸려 하면 400, 0으로 바꾸려 하면 400 INVALID_INPUT")
    void invalidDecrease() throws Exception {
        Long mine = applyAndGetId(bearer, "key-1", 3);

        mockMvc.perform(patch(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":3}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_DECREASE_QUANTITY"));
        mockMvc.perform(patch(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        verify(quotaService, never()).releaseWaiting(productId, userId, 0);
    }

    @Test
    @DisplayName("취소하면 CANCELLED·미배정 0이 되고 남은 수량만큼 한도를 복구하며, 다시 취소하면 409 (5.4.8)")
    void cancel() throws Exception {
        Long mine = applyAndGetId(bearer, "key-1", 4);

        mockMvc.perform(delete(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(quotaService).releaseWaiting(productId, userId, 4);
        Waitlist saved = waitlistMapper.findById(mine).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(WaitlistStatus.CANCELLED);
        assertThat(saved.getRemainingQuantity()).isZero();

        mockMvc.perform(delete(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WAITLIST_NOT_ACTIVE"));
        mockMvc.perform(get(WAITLISTS_URL + "/" + mine).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(jsonPath("$.data.currentRank").doesNotExist());
    }
}
