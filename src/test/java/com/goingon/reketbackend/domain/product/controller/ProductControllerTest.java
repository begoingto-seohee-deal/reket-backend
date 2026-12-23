package com.goingon.reketbackend.domain.product.controller;

import com.goingon.reketbackend.domain.product.support.ProductFixture;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@Transactional
class ProductControllerTest extends ProductFixture {

    private static final String LIST = "/api/v1/events/{eventId}/products";
    private static final String ITEM = "/api/v1/products/{productId}";
    private static final String STOCKS = "/api/v1/events/{eventId}/products/stocks";
    private static final String BODY = """
        {"name":"신상품","price":1200,"purchaseLimit":3,"initialStock":8}
        """;

    private MockMvc mvc;
    private String owner;

    @BeforeEach
    void authenticate(@Autowired MockMvc mvc, @Autowired JwtProvider jwt) {
        this.mvc = mvc;
        owner = "Bearer " + jwt.createAccessToken(userId);
    }

    @Test
    @DisplayName("소유자의 상품 등록은 201과 실제 생성한 상품 ID를 반환한다")
    void create() throws Exception {
        var response = mvc.perform(post(LIST, eventId).header(HttpHeaders.AUTHORIZATION, owner)
            .contentType(MediaType.APPLICATION_JSON).content(BODY));

        Long id = jdbc.queryForObject("SELECT product_id FROM products WHERE event_id = ? AND name = ?",
            Long.class, eventId, "신상품");
        response.andExpect(status().isCreated())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data").value(equalTo(id), Long.class));
    }

    @Test
    @DisplayName("비로그인 사용자도 이벤트별 목록과 상세의 판매 가능 재고를 조회한다")
    void publicReads() throws Exception {
        mvc.perform(get(LIST, eventId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data[0].productId").value(equalTo(productId), Long.class))
            .andExpect(jsonPath("$.data[0].availableStock").value(10));
        mvc.perform(get(ITEM, productId)).andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.productId").value(equalTo(productId), Long.class))
            .andExpect(jsonPath("$.data.availableStock").value(10))
            .andExpect(jsonPath("$.data.isDeleted").doesNotExist());
    }

    @Test
    @DisplayName("상점 소유자는 상품별 재고 현황을 상품 ID 순서로 조회하고, 삭제한 상품은 빠진다")
    void stockStatuses() throws Exception {
        jdbc.update("""
            UPDATE inventories SET available_stock = 1, hold_stock = 2, confirmed_stock = 3, pending_stock = 4
            WHERE product_id = ?
            """, productId);
        long second = createProduct();
        stock(second, 5, 0, 0, 0);
        long removed = createProduct();
        stock(removed, 7, 0, 0, 0);
        jdbc.update("UPDATE products SET is_deleted = TRUE WHERE product_id = ?", removed);

        mvc.perform(get(STOCKS, eventId).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].productId").value(equalTo(productId), Long.class))
            .andExpect(jsonPath("$.data[0].name").value("상품"))
            .andExpect(jsonPath("$.data[0].totalStock").value(10))
            .andExpect(jsonPath("$.data[0].availableStock").value(1))
            .andExpect(jsonPath("$.data[0].holdStock").value(2))
            .andExpect(jsonPath("$.data[0].confirmedStock").value(3))
            .andExpect(jsonPath("$.data[0].pendingStock").value(4))
            .andExpect(jsonPath("$.data[1].productId").value(equalTo(second), Long.class))
            .andExpect(jsonPath("$.data[1].availableStock").value(5));
    }

    @Test
    @DisplayName("상품이 없는 이벤트의 재고 현황은 빈 목록이고, 없는 이벤트는 404다")
    void stockStatusesEmptyOrMissing() throws Exception {
        jdbc.update("UPDATE products SET is_deleted = TRUE WHERE event_id = ?", eventId);
        mvc.perform(get(STOCKS, eventId).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(0));

        assertError(mvc.perform(get(STOCKS, Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, owner)),
            404, "EVENT_NOT_FOUND");
    }

    @Test
    @DisplayName("재고 현황은 비로그인 401, 상점 소유자가 아니면 403이고 수량을 내려주지 않는다")
    void stockStatusesOwnerOnly(@Autowired JwtProvider jwt) throws Exception {
        assertError(mvc.perform(get(STOCKS, eventId)), 401, "UNAUTHORIZED");

        jdbc.update("""
            INSERT INTO users(email, password, name, phone_number) VALUES (?, 'unused', '다른 사용자', '01012345678')
            """, UUID.randomUUID() + "@example.test");
        String other = "Bearer " + jwt.createAccessToken(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
        assertError(mvc.perform(get(STOCKS, eventId).header(HttpHeaders.AUTHORIZATION, other)),
            403, "STORE_ACCESS_DENIED");
    }

    @Test
    @DisplayName("소유자의 수정은 200과 변경된 상세 정보를 반환한다")
    void update() throws Exception {
        mvc.perform(patch(ITEM, productId).header(HttpHeaders.AUTHORIZATION, owner)
                .contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.productId").value(equalTo(productId), Long.class))
            .andExpect(jsonPath("$.data.name").value("신상품"))
            .andExpect(jsonPath("$.data.price").value(1200))
            .andExpect(jsonPath("$.data.purchaseLimit").value(3))
            .andExpect(jsonPath("$.data.availableStock").value(8));
    }

    @Test
    @DisplayName("소유자의 삭제는 200과 공통 성공 응답을 반환한다")
    void remove() throws Exception {
        mvc.perform(delete(ITEM, productId).header(HttpHeaders.AUTHORIZATION, owner))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data").doesNotExist());
        assertThat(deleted()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PATCH", "DELETE"})
    @DisplayName("비로그인 등록·수정·삭제 요청은 401로 거절한다")
    void loginRequired(String method) throws Exception {
        var request = switch (method) {
            case "POST" -> post(LIST, eventId);
            case "PATCH" -> patch(ITEM, productId);
            default -> delete(ITEM, productId);
        };
        assertError(mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(BODY)), 401, "UNAUTHORIZED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    @DisplayName("다른 사용자의 수정·삭제는 403으로 거절하고 원래 상품을 유지한다")
    void otherSeller(String method, @Autowired JwtProvider jwt) throws Exception {
        jdbc.update("""
            INSERT INTO users(email, password, name, phone_number) VALUES (?, 'unused', '다른 사용자', '01012345678')
            """, UUID.randomUUID() + "@example.test");
        String other = "Bearer " + jwt.createAccessToken(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class));
        var request = method.equals("PATCH") ? patch(ITEM, productId) : delete(ITEM, productId);
        var before = products.getProductDetail(productId);

        assertError(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, other)
            .contentType(MediaType.APPLICATION_JSON).content(BODY)), 403, "STORE_ACCESS_DENIED");
        assertThat(products.getProductDetail(productId)).isEqualTo(before);
        assertThat(deleted()).isFalse();
        assertThat(historyCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PATCH"})
    @DisplayName("등록·수정 요청의 초기 재고가 0이면 400 공통 오류를 반환한다")
    void invalidStock(String method) throws Exception {
        var request = method.equals("POST") ? post(LIST, eventId) : patch(ITEM, productId);
        assertError(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, owner)
            .contentType(MediaType.APPLICATION_JSON).content(BODY.replace(":8}", ":0}"))), 400, "INVALID_INPUT")
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.startsWith("initialStock:")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "PATCH", "DELETE"})
    @DisplayName("실재하지 않는 상품의 조회·수정·삭제는 404 상품 미존재 오류를 반환한다")
    void missingProduct(String method) throws Exception {
        long missing = jdbc.queryForObject("SELECT MAX(product_id) + 1 FROM products", Long.class);
        var request = switch (method) {
            case "GET" -> get(ITEM, missing);
            case "PATCH" -> patch(ITEM, missing);
            default -> delete(ITEM, missing);
        };

        assertError(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, owner)
            .contentType(MediaType.APPLICATION_JSON).content(BODY)), 404, "PRODUCT_NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    @DisplayName("활성 상품에 재고 행이 없으면 수정·삭제는 내부 정보를 숨긴 500 응답을 반환한다")
    void missingInventory(String method) throws Exception {
        long id = createProduct();
        var request = method.equals("PATCH") ? patch(ITEM, id) : delete(ITEM, id);

        assertError(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, owner)
            .contentType(MediaType.APPLICATION_JSON).content(BODY)), 500, "INTERNAL_SERVER_ERROR")
            .andExpect(jsonPath("$.message").value("서버 내부 오류가 발생했습니다."));

        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE product_id = ? AND is_deleted = FALSE",
            String.class, id)).isEqualTo("상품");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM inventories WHERE product_id = ?", Integer.class, id))
            .isZero();
    }

    private ResultActions assertError(ResultActions result, int statusCode, String code) throws Exception {
        return result.andExpect(status().is(statusCode))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.code").value(code))
            .andExpect(jsonPath("$.message").isNotEmpty())
            .andExpect(jsonPath("$.data").doesNotExist());
    }
}
