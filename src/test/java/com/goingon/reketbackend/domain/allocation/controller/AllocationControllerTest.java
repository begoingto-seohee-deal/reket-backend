package com.goingon.reketbackend.domain.allocation.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 배정 API의 HTTP 계약: 인증, 권한, 상태 코드, 응답 형식. 서비스는 실제 구현(주문 생성은 임시 구현 그대로)을 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AllocationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private String ownerBearer;
    private String otherBearer;
    private Long allocationId;

    @BeforeEach
    void setUp() {
        Long owner = createUser("alloc-api-owner@reket.com");
        Long other = createUser("alloc-api-other@reket.com");
        Long seller = createUser("alloc-api-seller@reket.com");
        ownerBearer = "Bearer " + jwtProvider.createAccessToken(owner);
        otherBearer = "Bearer " + jwtProvider.createAccessToken(other);

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, 'API 상점', '02-123-4567', '123-45-67890')""", seller, categoryId);
        Long storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, 'API 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        Long eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, 'API 모찌', 3000, 5)", eventId);
        Long productId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, 10, 0, 0, 8, 2)""", productId);

        Long waitlistId = waitlistService.apply(owner, new WaitlistApplyRequest(productId, 2), "api").waitlist().waitlistId();
        allocationService.allocate(productId);
        allocationId = jdbcTemplate.queryForObject(
                "SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ?", Long.class, waitlistId);
    }

    @Test
    @DisplayName("토큰 없이 배정 API를 부르면 401 UNAUTHORIZED")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/users/me/allocations")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/allocations/{id}", allocationId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/allocations/{id}/confirm", allocationId)).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/allocations/{id}/reject", allocationId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("내 배정 목록을 상태로 걸러 페이지로 조회한다")
    void getMyAllocations() throws Exception {
        mockMvc.perform(get("/api/v1/users/me/allocations").param("status", "RESERVED")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].allocationId").value(allocationId))
                .andExpect(jsonPath("$.data.content[0].quantity").value(2))
                .andExpect(jsonPath("$.data.content[0].status").value("RESERVED"))
                .andExpect(jsonPath("$.data.content[0].expiresAt").exists())
                .andExpect(jsonPath("$.data.totalElements").value(1));

        mockMvc.perform(get("/api/v1/users/me/allocations").param("status", "CONFIRMED")
                        .header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(jsonPath("$.data.totalElements").value(0));
        mockMvc.perform(get("/api/v1/users/me/allocations").header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    @DisplayName("남의 배정은 403, 없는 배정은 404")
    void ownerAndExistence() throws Exception {
        mockMvc.perform(get("/api/v1/allocations/{id}", allocationId).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ALLOCATION_ACCESS_DENIED"));
        mockMvc.perform(post("/api/v1/allocations/{id}/reject", allocationId).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/allocations/{id}", Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ALLOCATION_NOT_FOUND"));
    }

    @Test
    @DisplayName("확정하면 200과 CONFIRMED, 생성된 WAITLIST 주문 ID를 주고, 다시 확정하면 409 ALLOCATION_NOT_RESERVED (#53)")
    void confirm() throws Exception {
        mockMvc.perform(post("/api/v1/allocations/{id}/confirm", allocationId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allocation.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.orderId").isNumber());

        mockMvc.perform(post("/api/v1/allocations/{id}/confirm", allocationId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_NOT_RESERVED"));
    }

    @Test
    @DisplayName("거절하면 200과 REJECTED, 다시 거절하면 409 ALLOCATION_NOT_RESERVED")
    void reject() throws Exception {
        mockMvc.perform(post("/api/v1/allocations/{id}/reject", allocationId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.resolvedAt").exists());

        mockMvc.perform(post("/api/v1/allocations/{id}/reject", allocationId).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALLOCATION_NOT_RESERVED"));
    }

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "배정", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
