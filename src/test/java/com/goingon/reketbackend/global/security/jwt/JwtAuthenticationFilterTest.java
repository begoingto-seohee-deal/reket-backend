package com.goingon.reketbackend.global.security.jwt;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * JWT 필터 + SecurityConfig 통합 테스트.
 * 보호된 경로는 테스트 전용 컨트롤러로 확인하고, @AuthenticationPrincipal Long으로 userId가 전달되는지 검증한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, JwtAuthenticationFilterTest.PrincipalTestController.class})
class JwtAuthenticationFilterTest {

    private static final String PROTECTED_URL = "/api/v1/test/me";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private Clock clock;

    @Autowired
    private AccessTokenBlacklist blacklist;

    @RestController
    static class PrincipalTestController {

        @GetMapping(PROTECTED_URL)
        Long me(@AuthenticationPrincipal Long userId) {
            return userId;
        }
    }

    @Test
    @DisplayName("유효한 토큰이면 보호된 API에 접근하고 컨트롤러에서 userId를 받는다")
    void validToken() throws Exception {
        String token = jwtProvider.createAccessToken(42L);

        mockMvc.perform(get(PROTECTED_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().string("42"));
    }

    @Test
    @DisplayName("토큰이 없으면 401 UNAUTHORIZED를 반환한다")
    void noToken() throws Exception {
        mockMvc.perform(get(PROTECTED_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("위조된 토큰이면 401 UNAUTHORIZED를 반환한다")
    void invalidToken() throws Exception {
        mockMvc.perform(get(PROTECTED_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("만료된 토큰이면 401 UNAUTHORIZED를 반환한다")
    void expiredToken() throws Exception {
        Instant issuedAt = clock.instant().minus(jwtProperties.accessTokenExpiration()).minus(Duration.ofMinutes(1));
        JwtProvider pastProvider = new JwtProvider(jwtProperties, Clock.fixed(issuedAt, clock.getZone()));
        String expired = pastProvider.createAccessToken(42L);

        mockMvc.perform(get(PROTECTED_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("Bearer 형식이 아니면 인증하지 않는다")
    void notBearer() throws Exception {
        String token = jwtProvider.createAccessToken(42L);

        mockMvc.perform(get(PROTECTED_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Basic " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("공개 경로는 유효하지 않은 토큰이 있어도 막지 않는다")
    void publicPathWithInvalidToken() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("블랙리스트(로그아웃)에 오른 토큰이면 서명이 유효해도 401 UNAUTHORIZED")
    void blacklistedToken() throws Exception {
        String token = jwtProvider.createAccessToken(42L);
        blacklist.add(jwtProvider.parse(token).orElseThrow());

        mockMvc.perform(get(PROTECTED_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
