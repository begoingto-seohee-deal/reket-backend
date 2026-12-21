package com.goingon.reketbackend.global.security;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.AccessTokenBlacklist;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.goingon.reketbackend.global.security.jwt.RefreshTokenStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Redis 장애 시 인증 응답을 401(토큰 문제)과 503(인증 서비스 장애)으로 구분하는지 검증한다.
 * 블랙리스트·Refresh 토큰 저장소를 mock으로 바꿔 Redis 연결 실패를 흉내 낸다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class RedisUnavailableTest {

    private static final RedisConnectionFailureException REDIS_DOWN =
            new RedisConnectionFailureException("Unable to connect to Redis");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private AccessTokenBlacklist blacklist;

    @MockitoBean
    private RefreshTokenStore refreshTokenStore;

    private String bearer;

    @BeforeEach
    void setUp() {
        User user = User.create("redis-down@reket.com", passwordEncoder.encode("password1!"), "홍길동", "010-1234-5678");
        userMapper.insert(user);
        bearer = "Bearer " + jwtProvider.createAccessToken(user.getUserId());

        given(blacklist.contains(anyString())).willThrow(REDIS_DOWN);
        given(refreshTokenStore.issue(any())).willThrow(REDIS_DOWN);
        given(refreshTokenStore.consume(anyString())).willThrow(REDIS_DOWN);
    }

    @Test
    @DisplayName("블랙리스트를 확인할 수 없으면 유효한 토큰이어도 보호된 API는 503 SERVICE_UNAVAILABLE (통과시키지 않음)")
    void protectedApiReturns503() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("Redis 장애 중에도 공개 API는 토큰이 있어도 정상 동작한다")
    void publicApiStillWorks() throws Exception {
        mockMvc.perform(get("/api/v1/categories").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("토큰이 없거나 위조면 Redis 장애와 상관없이 401 UNAUTHORIZED")
    void invalidTokenIsStill401() throws Exception {
        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("Refresh 토큰을 저장할 수 없으면 로그인은 503 SERVICE_UNAVAILABLE")
    void loginReturns503() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"redis-down@reket.com\",\"password\":\"password1!\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    @DisplayName("Refresh 토큰을 확인할 수 없으면 재발급은 401이 아니라 503 (재로그인 유도 금지)")
    void reissueReturns503() throws Exception {
        mockMvc.perform(post("/api/v1/auth/reissue")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"some-refresh-token\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }
}
