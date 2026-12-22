package com.goingon.reketbackend.domain.quota.controller;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.equalTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class QuotaControllerTest extends InventoryQuotaFixture {

    private static final String MY_QUOTAS = "/api/v1/events/{eventId}/quotas/me";
    private MockMvc mvc;
    private String token;
    private long otherUserId;

    @BeforeEach
    void setUp(@Autowired MockMvc mvc, @Autowired JwtProvider jwt) {
        this.mvc = mvc;
        token = "Bearer " + jwt.createAccessToken(userId);
        jdbc.update("""
            INSERT INTO users(email, password, name, phone_number)
            VALUES (?, 'unused', '다른 사용자', '01000000000')
            """, UUID.randomUUID() + "@example.test");
        otherUserId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    // 픽스처는 기본 상품의 한도 행만 지우므로 추가 상품의 한도 행과 다른 사용자를 먼저 정리한다.
    @AfterEach
    void removeAddedRows() {
        jdbc.update("""
            DELETE q FROM user_product_quotas q JOIN products p USING (product_id) WHERE p.event_id = ?
            """, eventId);
        jdbc.update("DELETE FROM users WHERE user_id = ?", otherUserId);
    }

    @Test
    @DisplayName("이벤트 상품별 한도 현황을 상품 ID 순으로 반환하고 한도 행이 없는 상품은 구매 제한 전체가 남는다")
    void myQuotas() throws Exception {
        long secondProduct = createProduct();
        long deletedProduct = createProduct();
        jdbc.update("UPDATE products SET is_deleted = TRUE WHERE product_id = ?", deletedProduct);
        seedQuota(1, 1, 1);
        // 다른 사용자의 한도 사용량은 내 잔여 수량에 영향을 주지 않는다.
        jdbc.update("""
            INSERT INTO user_product_quotas(product_id, user_id, confirmed_quantity) VALUES (?, ?, 5)
            """, secondProduct, otherUserId);

        mvc.perform(get(MY_QUOTAS, eventId).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].productId").value(equalTo(productId), Long.class))
            .andExpect(jsonPath("$.data[0].purchaseLimit").value(5))
            .andExpect(jsonPath("$.data[0].confirmedQuantity").value(1))
            .andExpect(jsonPath("$.data[0].heldQuantity").value(1))
            .andExpect(jsonPath("$.data[0].waitingQuantity").value(1))
            .andExpect(jsonPath("$.data[0].remainingQuantity").value(2))
            .andExpect(jsonPath("$.data[1].productId").value(equalTo(secondProduct), Long.class))
            .andExpect(jsonPath("$.data[1].confirmedQuantity").value(0))
            .andExpect(jsonPath("$.data[1].remainingQuantity").value(5));
    }

    @Test
    @DisplayName("사용량이 구매 제한을 넘으면 잔여 수량은 0으로 반환한다")
    void remainingNeverNegative() throws Exception {
        seedQuota(3, 2, 1);

        mvc.perform(get(MY_QUOTAS, eventId).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].remainingQuantity").value(0));
    }

    @Test
    @DisplayName("없거나 삭제된 이벤트는 404, 인증이 없으면 401로 응답한다")
    void rejectMissingEventAndUnauthorized() throws Exception {
        long missing = jdbc.queryForObject("SELECT MAX(event_id) + 1 FROM sale_events", Long.class);
        mvc.perform(get(MY_QUOTAS, missing).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        jdbc.update("UPDATE sale_events SET is_deleted = TRUE WHERE event_id = ?", eventId);
        mvc.perform(get(MY_QUOTAS, eventId).header(HttpHeaders.AUTHORIZATION, token))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("EVENT_NOT_FOUND"));

        mvc.perform(get(MY_QUOTAS, eventId))
            .andExpect(status().isUnauthorized());
    }
}
