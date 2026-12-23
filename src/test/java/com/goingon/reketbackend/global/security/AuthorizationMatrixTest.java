package com.goingon.reketbackend.global.security;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.ai.client.AiTextClient;
import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.service.OrderService;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.security.jwt.AccessTokenBlacklist;
import com.goingon.reketbackend.global.security.jwt.JwtProperties;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * 사용자 권한 검증 매트릭스 (WBS 4.1.8, #55).
 * <p>
 * 모든 API를 표로 나열하고 같은 기준으로 검증한다.
 * <ul>
 *     <li>공개 API: 토큰 없이 200. 만료·위조 토큰을 붙여 보내도 비로그인으로 처리해 200</li>
 *     <li>인증 API(/auth/**): 토큰 없이 인증 필터에 막히지 않는다 (업무상 401 INVALID_CREDENTIALS 등은 허용)</li>
 *     <li>보호 API: 토큰 없음·위조·만료·로그아웃(블랙리스트) 토큰이면 401 UNAUTHORIZED</li>
 *     <li>판매자 권한(상점 주인, 12/14 합의): 남의 상점·이벤트·상품 변경은 403, 주인은 통과</li>
 *     <li>구매자 권한(본인 소유): 남의 대기·배정·주문 조회·변경은 403, 본인은 통과</li>
 * </ul>
 * "통과"는 인증·인가를 넘어 업무 로직까지 갔다는 뜻이다. 401·403은 물론, 자기 리소스에 404나 500이 나도 실패로 본다.
 * (업무 규칙에 따른 400·409 등은 허용) 같은 리소스를 이어서 쓰므로 삭제 API는 목록 맨 뒤에 둔다.
 * 실패한 행을 한 번에 모두 보도록 SoftAssertions로 모은다. 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AuthorizationMatrixTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private AccessTokenBlacklist accessTokenBlacklist;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private Long sellerA;
    private Long sellerB;
    private Long buyer;
    private Long otherBuyer;
    private Long storeId;
    private Long eventId;
    private Long productId;          // 판매 가능 재고가 있는 상품 (주문용)
    private Long soldOutProductId;   // 품절 상품 (대기·배정용)
    private Long waitlistId;
    private Long allocationId;
    private Long orderId;
    private Long notificationId;

    /** 판매자용 AI API(#126, #128)가 외부 AI를 부르지 않게 한다. 주인 요청이 실제로 끝까지 통과하는지 보려고 글을 돌려준다 */
    @MockitoBean
    private AiTextClient aiTextClient;

    /** HTTP 메서드, 경로, 본문(없으면 null), Idempotency-Key 필요 여부 */
    private record Endpoint(HttpMethod method, String path, String body, boolean idempotencyKey) {

        static Endpoint of(HttpMethod method, String path) {
            return new Endpoint(method, path, null, false);
        }

        static Endpoint of(HttpMethod method, String path, String body) {
            return new Endpoint(method, path, body, false);
        }

        static Endpoint withKey(HttpMethod method, String path, String body) {
            return new Endpoint(method, path, body, true);
        }

        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    @BeforeEach
    void setUp() {
        given(aiTextClient.generate(anyString(), anyString())).willReturn("AI가 만든 글");
        sellerA = createUser("seller-a");
        sellerB = createUser("seller-b");
        buyer = createUser("buyer");
        otherBuyer = createUser("other-buyer");

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '권한 상점', '02-123-4567', '123-45-67890')""", sellerA, categoryId);
        storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '권한 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        eventId = lastInsertId();
        productId = insertProduct("판매 중 모찌", 10, 10, 0, 0);
        soldOutProductId = insertProduct("품절 모찌", 10, 0, 8, 2);   // 확정 8, 취소로 돌아온 보류 2

        // 구매자 리소스: 대기(3개 중 2개 배정, 1개 남음), 배정, 주문
        waitlistId = waitlistService.apply(buyer, new WaitlistApplyRequest(soldOutProductId, 3), "authz-wait")
                .waitlist().waitlistId();
        allocationService.allocate(soldOutProductId);
        allocationId = jdbcTemplate.queryForObject(
                "SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ?", Long.class, waitlistId);
        orderService.create(buyer, eventId, new CreateOrderRequest(List.of(new OrderItemRequest(productId, 1))),
                "authz-order");
        orderId = jdbcTemplate.queryForObject("SELECT order_id FROM orders WHERE user_id = ?", Long.class, buyer);
        // 배정할 때 배정 알림이 함께 저장된다 (#60)
        notificationId = jdbcTemplate.queryForObject(
                "SELECT notification_id FROM notifications WHERE allocation_id = ?", Long.class, allocationId);
    }

    // ---- 표 ----

    private List<Endpoint> publicEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.GET, "/api/v1/time"),
                Endpoint.of(HttpMethod.GET, "/api/v1/categories"),
                Endpoint.of(HttpMethod.GET, "/api/v1/stores"),
                Endpoint.of(HttpMethod.GET, "/api/v1/stores/" + storeId),
                Endpoint.of(HttpMethod.GET, "/api/v1/events"),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId + "/products"),
                Endpoint.of(HttpMethod.GET, "/api/v1/products/" + productId)
        );
    }

    /** 인증 API. 공개 경로라 토큰 없이 호출한다. 업무상 401(로그인 실패, 잘못된 Refresh 토큰)을 돌려줄 수 있다. */
    private List<Endpoint> authEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.POST, "/api/v1/auth/signup", """
                        {"email":"authz-signup@reket.com","password":"Passw0rd!","name":"가입","phoneNumber":"010-1234-5678"}"""),
                Endpoint.of(HttpMethod.POST, "/api/v1/auth/login",
                        "{\"email\":\"authz-nobody@reket.com\",\"password\":\"Passw0rd!\"}"),
                Endpoint.of(HttpMethod.POST, "/api/v1/auth/reissue", "{\"refreshToken\":\"not-a-refresh-token\"}"),
                Endpoint.of(HttpMethod.POST, "/api/v1/auth/logout", "{\"refreshToken\":\"not-a-refresh-token\"}")
        );
    }

    /** 판매자(상점 주인)만 할 수 있는 API */
    private List<Endpoint> sellerOwnedEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.PATCH, "/api/v1/stores/" + storeId, storeBody()),
                Endpoint.of(HttpMethod.POST, "/api/v1/events", eventBody()),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/events/" + eventId, "{\"title\":\"권한 수정\"}"),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId + "/orders"),
                Endpoint.of(HttpMethod.POST, "/api/v1/events/" + eventId + "/products", productBody()),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/products/" + productId, "{\"name\":\"권한 수정\"}"),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId + "/products/stocks"),
                // 판매자용 AI (#126, #128): 상점·이벤트 주인만
                aiEndpoints().get(0),
                aiEndpoints().get(1),
                // 삭제는 맨 뒤에, 하위 리소스부터 (앞에서 지우면 뒤 API가 권한 검사 전에 404가 난다)
                Endpoint.of(HttpMethod.DELETE, "/api/v1/products/" + productId),
                Endpoint.of(HttpMethod.DELETE, "/api/v1/events/" + eventId),
                Endpoint.of(HttpMethod.DELETE, "/api/v1/stores/" + storeId)
        );
    }

    /**
     * 판매자용 AI API (#126, #128). AI는 mock이라 주인 요청은 200이어야 한다.
     * 주인 통과 기준(401·403·404·500이 아님)만으로는 AI가 실패한 502도 통과하므로 이 API들은 200을 따로 확인한다.
     */
    private List<Endpoint> aiEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.POST, "/api/v1/ai/event-descriptions",
                        "{\"storeId\":%d,\"title\":\"권한 소개글\",\"tone\":\"FRIENDLY\"}".formatted(storeId)),
                Endpoint.of(HttpMethod.POST, "/api/v1/events/" + eventId + "/ai/analysis",
                        "{\"question\":\"어떤 상품이 잘 팔렸나요?\"}")
        );
    }

    /** 구매자 본인만 할 수 있는 API */
    private List<Endpoint> buyerOwnedEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.GET, "/api/v1/waitlists/" + waitlistId),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/waitlists/" + waitlistId, "{\"quantity\":1}"),
                Endpoint.of(HttpMethod.DELETE, "/api/v1/waitlists/" + waitlistId),
                Endpoint.of(HttpMethod.GET, "/api/v1/allocations/" + allocationId),
                Endpoint.of(HttpMethod.POST, "/api/v1/allocations/" + allocationId + "/confirm"),
                Endpoint.of(HttpMethod.POST, "/api/v1/allocations/" + allocationId + "/reject"),
                Endpoint.of(HttpMethod.GET, "/api/v1/orders/" + orderId),
                Endpoint.of(HttpMethod.POST, "/api/v1/orders/" + orderId + "/confirm"),
                Endpoint.of(HttpMethod.POST, "/api/v1/orders/" + orderId + "/cancel"),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/notifications/" + notificationId + "/read")
        );
    }

    /** 로그인만 하면 되는 API (자기 데이터만 다루거나 새로 만든다) */
    private List<Endpoint> authenticatedEndpoints() {
        return List.of(
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me"),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/users/me", "{\"name\":\"권한\",\"phoneNumber\":\"010-1234-5678\"}"),
                // 회원 탈퇴: 틀린 비밀번호라 실제로 탈퇴되지 않고 400 PASSWORD_MISMATCH (인증·인가는 통과)
                Endpoint.of(HttpMethod.DELETE, "/api/v1/users/me", "{\"password\":\"Wrong-pass1!\"}"),
                Endpoint.of(HttpMethod.POST, "/api/v1/stores", storeBody()),
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/stores"),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId + "/quotas/me"),
                // 접속 대기열 (#103): 줄 서기 → 내 순번 → 나가기 순서 (줄에 없으면 내 순번이 404라서)
                Endpoint.of(HttpMethod.POST, "/api/v1/events/" + eventId + "/queue"),
                Endpoint.of(HttpMethod.GET, "/api/v1/events/" + eventId + "/queue/me"),
                Endpoint.of(HttpMethod.DELETE, "/api/v1/events/" + eventId + "/queue/me"),
                Endpoint.withKey(HttpMethod.POST, "/api/v1/events/" + eventId + "/orders",
                        "{\"items\":[{\"productId\":%d,\"quantity\":1}]}".formatted(productId)),
                Endpoint.of(HttpMethod.GET, "/api/v1/orders"),
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/notifications/unread-count"),
                Endpoint.withKey(HttpMethod.POST, "/api/v1/waitlists",
                        "{\"productId\":%d,\"quantity\":1}".formatted(soldOutProductId)),
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/waitlists"),
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/allocations"),
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/notifications"),
                Endpoint.of(HttpMethod.PATCH, "/api/v1/users/me/notifications/read-all"),
                // SSE 구독: 유효한 토큰이면 비동기 응답이 시작된다(200). MockMvc는 스트림이 끝나길 기다리지 않는다
                Endpoint.of(HttpMethod.GET, "/api/v1/users/me/notifications/stream")
        );
    }

    private List<Endpoint> protectedEndpoints() {
        List<Endpoint> all = new ArrayList<>();
        all.addAll(authenticatedEndpoints());
        all.addAll(sellerOwnedEndpoints());
        all.addAll(buyerOwnedEndpoints());
        return all;
    }

    // ---- 검증 ----

    @Test
    @DisplayName("공개 API는 토큰 없이 200")
    void publicEndpointsAllowAnonymous() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (Endpoint endpoint : publicEndpoints()) {
            softly.assertThat(perform(endpoint, null).getStatus()).as(endpoint.toString()).isEqualTo(200);
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("공개 API에 만료·위조 토큰을 붙여 보내도 비로그인으로 처리해 200 (오래된 토큰을 붙인 프론트 요청)")
    void publicEndpointsIgnoreInvalidTokens() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (Endpoint endpoint : publicEndpoints()) {
            softly.assertThat(perform(endpoint, "Bearer " + expiredToken(buyer)).getStatus())
                    .as(endpoint + " [만료 토큰]").isEqualTo(200);
            softly.assertThat(perform(endpoint, "Bearer not-a-jwt").getStatus())
                    .as(endpoint + " [위조 토큰]").isEqualTo(200);
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("인증 API는 토큰 없이 호출해도 인증 필터에 막히지 않는다 (UNAUTHORIZED가 아니다)")
    void authEndpointsAreOpen() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        for (Endpoint endpoint : authEndpoints()) {
            MockHttpServletResponse response = perform(endpoint, null);
            softly.assertThat(response.getStatus()).as(endpoint.toString()).isNotIn(403, 404, 500);
            softly.assertThat(code(response)).as(endpoint + " code").isNotEqualTo("UNAUTHORIZED");
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("보호 API는 토큰 없음·위조·만료·로그아웃 토큰이면 모두 401 UNAUTHORIZED")
    void protectedEndpointsRejectInvalidTokens() throws Exception {
        List<String[]> tokens = List.of(
                new String[]{"토큰 없음", null},
                new String[]{"위조 토큰", "Bearer not-a-jwt"},
                new String[]{"만료 토큰", "Bearer " + expiredToken(buyer)},
                new String[]{"로그아웃 토큰", "Bearer " + blacklistedToken(buyer)}
        );
        SoftAssertions softly = new SoftAssertions();
        for (Endpoint endpoint : protectedEndpoints()) {
            for (String[] token : tokens) {
                MockHttpServletResponse response = perform(endpoint, token[1]);
                String label = endpoint + " [" + token[0] + "]";
                softly.assertThat(response.getStatus()).as(label).isEqualTo(401);
                softly.assertThat(code(response)).as(label + " code").isEqualTo("UNAUTHORIZED");
            }
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("탈퇴한 회원의 토큰으로 내 정보를 조회하면 401")
    void deletedUserToken() throws Exception {
        String bearer = bearer(buyer);
        jdbcTemplate.update("UPDATE users SET is_deleted = TRUE WHERE user_id = ?", buyer);

        MockHttpServletResponse response = perform(Endpoint.of(HttpMethod.GET, "/api/v1/users/me"), bearer);

        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(response.getStatus()).isEqualTo(401);
        softly.assertThat(code(response)).isEqualTo("UNAUTHORIZED");
        softly.assertAll();
    }

    @Test
    @DisplayName("판매자 권한: 다른 판매자가 남의 상점·이벤트·상품을 변경하면 403, 주인은 통과")
    void sellerOwnership() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        String other = bearer(sellerB);
        for (Endpoint endpoint : sellerOwnedEndpoints()) {
            MockHttpServletResponse response = perform(endpoint, other);
            softly.assertThat(response.getStatus()).as(endpoint + " [다른 판매자]").isEqualTo(403);
            softly.assertThat(code(response)).as(endpoint + " [다른 판매자] code").isEqualTo("STORE_ACCESS_DENIED");
        }
        String owner = bearer(sellerA);
        List<Endpoint> ai = aiEndpoints();
        for (Endpoint endpoint : sellerOwnedEndpoints()) {
            int status = perform(endpoint, owner).getStatus();
            if (ai.contains(endpoint)) {
                softly.assertThat(status).as(endpoint + " [주인, AI 끝까지 성공]").isEqualTo(200);
            } else {
                softly.assertThat(status).as(endpoint + " [주인]").isNotIn(401, 403, 404, 500);
            }
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("구매자 권한: 다른 구매자가 남의 대기·배정·주문을 조회·변경하면 403, 본인은 통과")
    void buyerOwnership() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        String other = bearer(otherBuyer);
        for (Endpoint endpoint : buyerOwnedEndpoints()) {
            MockHttpServletResponse response = perform(endpoint, other);
            softly.assertThat(response.getStatus()).as(endpoint + " [다른 구매자]").isEqualTo(403);
            softly.assertThat(code(response)).as(endpoint + " [다른 구매자] code").endsWith("_ACCESS_DENIED");
        }
        String owner = bearer(buyer);
        for (Endpoint endpoint : buyerOwnedEndpoints()) {
            softly.assertThat(perform(endpoint, owner).getStatus()).as(endpoint + " [본인]").isNotIn(401, 403, 404, 500);
        }
        softly.assertAll();
    }

    @Test
    @DisplayName("로그인만 하면 되는 API는 유효한 토큰이면 통과한다")
    void authenticatedEndpointsAllowValidToken() throws Exception {
        SoftAssertions softly = new SoftAssertions();
        String token = bearer(otherBuyer);
        for (Endpoint endpoint : authenticatedEndpoints()) {
            softly.assertThat(perform(endpoint, token).getStatus()).as(endpoint.toString()).isNotIn(401, 403, 404, 500);
        }
        softly.assertAll();
    }

    // ---- 도구 ----

    private MockHttpServletResponse perform(Endpoint endpoint, String authorization) throws Exception {
        MockHttpServletRequestBuilder builder = request(endpoint.method(), endpoint.path());
        if (authorization != null) {
            builder.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        if (endpoint.idempotencyKey()) {
            builder.header("Idempotency-Key", UUID.randomUUID().toString());
        }
        if (endpoint.body() != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(endpoint.body());
        }
        return mockMvc.perform(builder).andReturn().getResponse();
    }

    private static String code(MockHttpServletResponse response) throws Exception {
        String body = response.getContentAsString();
        if (body.isEmpty()) {
            return null;
        }
        try {
            return JsonPath.read(body, "$.code");
        } catch (PathNotFoundException e) {
            return null;   // 성공 응답에는 code가 없을 수 있다
        }
    }

    private String bearer(Long userId) {
        return "Bearer " + jwtProvider.createAccessToken(userId);
    }

    private String expiredToken(Long userId) {
        Instant issuedAt = clock.instant().minus(jwtProperties.accessTokenExpiration()).minus(Duration.ofMinutes(1));
        return new JwtProvider(jwtProperties, Clock.fixed(issuedAt, clock.getZone())).createAccessToken(userId);
    }

    /** 로그아웃처럼 토큰을 블랙리스트(Redis)에 올린다 */
    private String blacklistedToken(Long userId) {
        String token = jwtProvider.createAccessToken(userId);
        accessTokenBlacklist.add(jwtProvider.parse(token).orElseThrow());
        return token;
    }

    private String storeBody() {
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        return """
                {"categoryId":%d,"name":"권한 상점2","phoneNumber":"02-123-4567","businessRegistrationNumber":"123-45-67890"}"""
                .formatted(categoryId);
    }

    private String eventBody() {
        LocalDateTime start = LocalDateTime.now(clock).plusDays(1).withNano(0);
        return """
                {"storeId":%d,"title":"권한 이벤트2","startAt":"%s","endAt":"%s","cancelDeadlineAt":"%s","allocationEndAt":"%s"}"""
                .formatted(storeId, start, start.plusDays(1), start.plusDays(1), start.plusDays(2));
    }

    private static String productBody() {
        return "{\"name\":\"권한 상품\",\"price\":1000,\"purchaseLimit\":2,\"initialStock\":5}";
    }

    private Long createUser(String prefix) {
        User user = User.create(prefix + "-authz@reket.com", "{bcrypt}hashed", "권한", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long insertProduct(String name, int total, int available, int confirmed, int pending) {
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, ?, 3000, 5)",
                eventId, name);
        Long id = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, ?, 0, ?, ?)""", id, total, available, confirmed, pending);
        return id;
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
