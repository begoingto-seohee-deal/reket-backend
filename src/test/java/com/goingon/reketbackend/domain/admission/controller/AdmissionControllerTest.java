package com.goingon.reketbackend.domain.admission.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.event.service.EventService;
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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 접속 대기열 API 통합 테스트 (5.7 ①, #103). 줄은 실제 Redis, 이벤트는 실제 MySQL(Testcontainers)을 쓴다.
 * DB는 @Transactional로 롤백되고, Redis 키는 이벤트마다 달라서(자동 증가 ID) 테스트끼리 섞이지 않는다.
 */
// 줄 순번만 확인하는 테스트라 바로 입장되지 않게 최대 입장 인원을 0으로 둔다 (입장 처리는 AdmissionAdmitTest)
@SpringBootTest(properties = "reket.admission.max-admitted=0")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AdmissionControllerTest {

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
    private EventService eventService;

    private Long sellerId;
    private Long userId;
    private String bearer;
    private String otherBearer;
    private String thirdBearer;
    private Long storeId;
    private Long eventId;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        now = LocalDateTime.now(clock);
        sellerId = createUser("seller");
        userId = createUser("buyer");
        bearer = bearerOf(userId);
        otherBearer = bearerOf(createUser("other"));
        thirdBearer = bearerOf(createUser("third"));

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '대기열 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        storeId = lastInsertId();
        eventId = insertEvent(now.minusHours(1), now.plusHours(2));   // 판매 중
    }

    // ---- 줄 서기 ----

    @Test
    @DisplayName("줄을 서면 WAITING과 순번·대기 인원을 돌려주고, 다음 사람은 뒤 순번을 받는다")
    void enterIssuesRanksInOrder() throws Exception {
        enter(bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("WAITING"))
                .andExpect(jsonPath("$.data.rank").value(1))
                .andExpect(jsonPath("$.data.waitingCount").value(1))
                .andExpect(jsonPath("$.data.admittedUntil").value(nullValue()));

        enter(otherBearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rank").value(2))
                .andExpect(jsonPath("$.data.waitingCount").value(2));
    }

    @Test
    @DisplayName("같은 사용자가 다시 줄을 서도(새로고침·다른 탭) 자리는 하나이고 처음 순번을 유지한다")
    void reEnterKeepsFirstRank() throws Exception {
        enter(bearer);
        enter(otherBearer);

        enter(bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rank").value(1))
                .andExpect(jsonPath("$.data.waitingCount").value(2));
        // 재진입이 순서 번호를 쓰지 않아서 다음 사람은 3번
        enter(thirdBearer).andExpect(jsonPath("$.data.rank").value(3));
    }

    @Test
    @DisplayName("판매 시작 전이면 409 ADMISSION_NOT_ON_SALE이고 줄을 만들지 않는다")
    void enterBeforeSaleIsRejected() throws Exception {
        Long upcoming = insertEvent(now.plusMinutes(30), now.plusHours(2));

        enter(bearer, upcoming).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMISSION_NOT_ON_SALE"));
        assertThat(redisTemplate.hasKey("admission:{" + upcoming + "}:waiting")).isFalse();
    }

    @Test
    @DisplayName("판매가 끝났으면 409 ADMISSION_NOT_ON_SALE")
    void enterAfterSaleIsRejected() throws Exception {
        Long ended = insertEvent(now.minusHours(3), now.minusMinutes(1));

        enter(bearer, ended).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADMISSION_NOT_ON_SALE"));
    }

    @Test
    @DisplayName("없는 이벤트면 404 EVENT_NOT_FOUND")
    void enterUnknownEvent() throws Exception {
        enter(bearer, Long.MAX_VALUE).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));
    }

    @Test
    @DisplayName("이미 입장해 있으면 ADMITTED와 입장 만료 시각을 돌려준다")
    void enterWhenAdmitted() throws Exception {
        LocalDateTime admittedUntil = now.plusMinutes(5).withNano(0);
        admit(userId, admittedUntil);

        enter(bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ADMITTED"))
                .andExpect(jsonPath("$.data.rank").value(nullValue()))
                .andExpect(jsonPath("$.data.waitingCount").value(nullValue()))
                .andExpect(jsonPath("$.data.admittedUntil").value(startsWith(admittedUntil.toString())));
    }

    @Test
    @DisplayName("입장 만료 시각이 지났으면 입장 목록에서 빠지고 새로 줄을 선다")
    void enterAfterAdmissionExpired() throws Exception {
        admit(userId, now.minusSeconds(1));

        enter(bearer).andExpect(jsonPath("$.data.status").value("WAITING"))
                .andExpect(jsonPath("$.data.rank").value(1));
        assertThat(redisTemplate.opsForZSet().score(activeKey(), userId.toString())).isNull();
    }

    @Test
    @DisplayName("줄의 키는 판매 종료 1시간 뒤에 만료된다")
    void keysExpireAfterSaleEnds() throws Exception {
        enter(bearer);

        long expected = Duration.between(now, now.plusHours(3)).toSeconds();   // 종료 2시간 뒤 + 1시간
        for (String suffix : new String[]{"seq", "waiting", "seen"}) {
            Long ttl = redisTemplate.getExpire("admission:{" + eventId + "}:" + suffix, TimeUnit.SECONDS);
            assertThat(ttl).as(suffix).isBetween(expected - 60, expected);
        }
    }

    @Test
    @DisplayName("판매 중인 이벤트의 판매 기간은 한 번만 조회한다 (시작 정각에 몰려도 DB를 매번 읽지 않음)")
    void salePeriodIsLoadedOnceWhileOnSale() throws Exception {
        enter(bearer);
        enter(otherBearer);
        enter(thirdBearer);

        verify(eventService, times(1)).getEventDetail(eventId);
    }

    @Test
    @DisplayName("판매 시작 전 이벤트는 판매 기간을 저장하지 않고 매번 조회한다 (시작 전에는 일정이 바뀔 수 있음)")
    void salePeriodIsNotCachedBeforeSale() throws Exception {
        Long upcoming = insertEvent(now.plusMinutes(30), now.plusHours(2));

        enter(bearer, upcoming);
        enter(bearer, upcoming);

        verify(eventService, times(2)).getEventDetail(upcoming);
    }

    // ---- 내 순번 ----

    @Test
    @DisplayName("내 순번 조회: 대기 중이면 순번을 주고, 앞 사람이 나가면 순번이 당겨진다")
    void statusShowsCurrentRank() throws Exception {
        enter(otherBearer);
        enter(bearer);

        getStatus(bearer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("WAITING"))
                .andExpect(jsonPath("$.data.rank").value(2))
                .andExpect(jsonPath("$.data.waitingCount").value(2));

        leave(otherBearer);

        getStatus(bearer).andExpect(jsonPath("$.data.rank").value(1))
                .andExpect(jsonPath("$.data.waitingCount").value(1));
    }

    @Test
    @DisplayName("내 순번 조회는 마지막 확인 시각을 갱신한다 (이탈 판단용)")
    void statusRefreshesLastSeen() throws Exception {
        enter(bearer);
        redisTemplate.opsForZSet().add(seenKey(), userId.toString(), 0);

        getStatus(bearer);

        Double seen = redisTemplate.opsForZSet().score(seenKey(), userId.toString());
        assertThat(seen).isNotNull().isGreaterThan(0);
    }

    @Test
    @DisplayName("입장해 있으면 내 상태는 ADMITTED와 입장 만료 시각")
    void statusWhenAdmitted() throws Exception {
        LocalDateTime admittedUntil = now.plusMinutes(5).withNano(0);
        admit(userId, admittedUntil);

        getStatus(bearer).andExpect(jsonPath("$.data.status").value("ADMITTED"))
                .andExpect(jsonPath("$.data.admittedUntil").value(startsWith(admittedUntil.toString())));
    }

    @Test
    @DisplayName("줄에 없는데 조회하면 404 ADMISSION_NOT_ENTERED")
    void statusWithoutEntering() throws Exception {
        getStatus(bearer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ADMISSION_NOT_ENTERED"));
    }

    @Test
    @DisplayName("입장 만료 시각이 지났으면 조회도 404 ADMISSION_NOT_ENTERED (다시 줄을 서야 함)")
    void statusAfterAdmissionExpired() throws Exception {
        admit(userId, now.minusSeconds(1));

        getStatus(bearer).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ADMISSION_NOT_ENTERED"));
    }

    // ---- 나가기 ----

    @Test
    @DisplayName("나가면 줄에서 빠지고, 다시 나가도 200 (멱등)")
    void leaveRemovesFromQueue() throws Exception {
        enter(bearer);

        leave(bearer).andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));
        getStatus(bearer).andExpect(status().isNotFound());

        leave(bearer).andExpect(status().isOk());
    }

    @Test
    @DisplayName("입장한 사람이 나가면 입장을 반납한다")
    void leaveReturnsAdmission() throws Exception {
        admit(userId, now.plusMinutes(5));

        leave(bearer).andExpect(status().isOk());

        assertThat(redisTemplate.opsForZSet().score(activeKey(), userId.toString())).isNull();
    }

    @Test
    @DisplayName("나갔다가 다시 줄을 서면 맨 뒤로 간다")
    void reEnterAfterLeaveGoesToBack() throws Exception {
        enter(bearer);
        enter(otherBearer);
        leave(bearer);

        enter(bearer).andExpect(jsonPath("$.data.rank").value(2));
    }

    @Test
    @DisplayName("토큰이 없으면 세 API 모두 401")
    void requiresLogin() throws Exception {
        mockMvc.perform(post(queueUrl(eventId))).andExpect(status().isUnauthorized());
        mockMvc.perform(get(queueUrl(eventId) + "/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(delete(queueUrl(eventId) + "/me")).andExpect(status().isUnauthorized());
    }

    // ---- 도우미 ----

    private ResultActions enter(String token) throws Exception {
        return enter(token, eventId);
    }

    private ResultActions enter(String token, Long targetEventId) throws Exception {
        return mockMvc.perform(post(queueUrl(targetEventId)).header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions getStatus(String token) throws Exception {
        return mockMvc.perform(get(queueUrl(eventId) + "/me").header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions leave(String token) throws Exception {
        return mockMvc.perform(delete(queueUrl(eventId) + "/me").header(HttpHeaders.AUTHORIZATION, token));
    }

    /** 입장 처리(②)가 아직 없어서 입장 목록에 직접 넣는다 */
    private void admit(Long targetUserId, LocalDateTime admittedUntil) {
        long millis = admittedUntil.atZone(clock.getZone()).toInstant().toEpochMilli();
        redisTemplate.opsForZSet().add(activeKey(), targetUserId.toString(), millis);
    }

    private String activeKey() {
        return "admission:{" + eventId + "}:active";
    }

    private String seenKey() {
        return "admission:{" + eventId + "}:seen";
    }

    private static String queueUrl(Long targetEventId) {
        return "/api/v1/events/" + targetEventId + "/queue";
    }

    private Long insertEvent(LocalDateTime startAt, LocalDateTime endAt) {
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '대기열 이벤트', ?, ?, ?, ?)""",
                storeId, startAt, endAt, endAt, endAt.plusDays(1));
        return lastInsertId();
    }

    private Long createUser(String name) {
        User user = User.create(name + "-admission@reket.com", "{bcrypt}hashed", name, "010-1234-5678");
        userMapper.insert(user);
        return user.getUserId();
    }

    private String bearerOf(Long targetUserId) {
        return "Bearer " + jwtProvider.createAccessToken(targetUserId);
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
