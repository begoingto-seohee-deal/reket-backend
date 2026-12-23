package com.goingon.reketbackend.domain.ai.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.ai.client.AiTextClient;
import com.goingon.reketbackend.domain.ai.exception.AiErrorCode;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 소개글 생성 API 통합 테스트. 상점은 실제 MySQL, 호출 횟수는 실제 Redis를 쓰고 외부 AI만 가짜로 바꾼다.
 */
@SpringBootTest(properties = "reket.ai.daily-limit=2")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AiControllerTest {

    private static final String URL = "/api/v1/ai/event-descriptions";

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
    private Long storeId;

    @BeforeEach
    void setUp() {
        Long ownerId = createUser("ai-owner");
        ownerBearer = bearerOf(ownerId);
        otherBearer = bearerOf(createUser("ai-other"));
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, 'AI 상점', '02-123-4567', '123-45-67890')""", ownerId, categoryId);
        storeId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        given(aiTextClient.generate(anyString(), anyString())).willReturn("달콤한 모찌를 준비했어요.");
    }

    @Test
    @DisplayName("상점 주인이 요청하면 초안을 돌려주고, 제목·키워드·말투가 AI에 전달된다")
    void generates() throws Exception {
        request(ownerBearer, body("딸기 모찌", "\"선물 포장\"", "FRIENDLY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.description").value("달콤한 모찌를 준비했어요."));

        ArgumentCaptor<String> instructions = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> input = ArgumentCaptor.forClass(String.class);
        verify(aiTextClient).generate(instructions.capture(), input.capture());
        assertThat(instructions.getValue()).contains("친근하고");
        assertThat(input.getValue()).contains("딸기 모찌", "선물 포장");
    }

    @Test
    @DisplayName("키워드는 없어도 된다")
    void keywordsAreOptional() throws Exception {
        request(ownerBearer, body("딸기 모찌", "null", "CLEAN")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("다른 판매자의 상점이면 403이고 AI를 부르지 않는다")
    void rejectsOtherSeller() throws Exception {
        request(otherBearer, body("딸기 모찌", "null", "FRIENDLY"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STORE_ACCESS_DENIED"));

        verify(aiTextClient, never()).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("로그인하지 않으면 401이다")
    void requiresLogin() throws Exception {
        mockMvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(body("딸기 모찌", "null", "FRIENDLY")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("빈 제목, 150자를 넘는 제목, 없는 말투는 400이고 AI를 부르지 않는다")
    void rejectsInvalidInput() throws Exception {
        request(ownerBearer, body(" ", "null", "FRIENDLY")).andExpect(status().isBadRequest());
        request(ownerBearer, body("가".repeat(151), "null", "FRIENDLY")).andExpect(status().isBadRequest());
        request(ownerBearer, body("딸기 모찌", "null", "ANGRY")).andExpect(status().isBadRequest());

        verify(aiTextClient, never()).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("하루 한도를 넘기면 429이고 AI를 더 부르지 않는다")
    void limitsDailyUsage() throws Exception {
        String body = body("딸기 모찌", "null", "FRIENDLY");
        request(ownerBearer, body).andExpect(status().isOk());
        request(ownerBearer, body).andExpect(status().isOk());

        request(ownerBearer, body)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_DAILY_LIMIT_EXCEEDED"));
        verify(aiTextClient, times(2)).generate(anyString(), anyString());
    }

    @Test
    @DisplayName("AI가 실패하면 502와 안내를 돌려준다")
    void reportsAiFailure() throws Exception {
        given(aiTextClient.generate(anyString(), anyString()))
                .willThrow(new BusinessException(AiErrorCode.AI_GENERATION_FAILED));

        request(ownerBearer, body("딸기 모찌", "null", "FRIENDLY"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_GENERATION_FAILED"));
    }

    private ResultActions request(String bearer, String body) throws Exception {
        return mockMvc.perform(post(URL).header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String body(String title, String keywordsJson, String tone) {
        return """
                {"storeId":%d,"title":"%s","keywords":%s,"tone":"%s"}""".formatted(storeId, title, keywordsJson, tone);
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
