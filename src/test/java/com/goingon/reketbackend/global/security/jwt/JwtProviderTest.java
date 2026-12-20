package com.goingon.reketbackend.global.security.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtProviderTest {

    private static final String SECRET = "reket-test-only-jwt-secret-key-0123456789";
    private static final Duration EXPIRATION = Duration.ofHours(1);
    private static final Instant NOW = Instant.parse("2026-12-17T00:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    private static JwtProvider provider(String secret, Instant now) {
        return new JwtProvider(new JwtProperties(secret, EXPIRATION, Duration.ofDays(7)), Clock.fixed(now, ZONE));
    }

    @Test
    @DisplayName("발급한 토큰에서 userId를 꺼낼 수 있다")
    void createAndParse() {
        JwtProvider jwtProvider = provider(SECRET, NOW);

        String token = jwtProvider.createAccessToken(7L);

        assertThat(jwtProvider.parseUserId(token)).contains(7L);
        assertThat(jwtProvider.getAccessTokenExpirationSeconds()).isEqualTo(3600L);
    }

    @Test
    @DisplayName("만료 직전까지는 유효하고, 만료 시각이 지나면 empty를 반환한다")
    void expired() {
        String token = provider(SECRET, NOW).createAccessToken(7L);

        assertThat(provider(SECRET, NOW.plus(EXPIRATION).minusSeconds(1)).parseUserId(token)).contains(7L);
        assertThat(provider(SECRET, NOW.plus(EXPIRATION).plusSeconds(1)).parseUserId(token)).isEmpty();
    }

    @Test
    @DisplayName("다른 키로 서명된 토큰이나 변조된 토큰은 empty를 반환한다")
    void invalidSignature() {
        JwtProvider jwtProvider = provider(SECRET, NOW);
        String otherKeyToken = provider("another-test-only-jwt-secret-key-9876543210", NOW).createAccessToken(7L);
        String token = jwtProvider.createAccessToken(7L);
        String[] parts = token.split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"sub\":\"8\"}".getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThat(jwtProvider.parseUserId(otherKeyToken)).isEmpty();
        assertThat(jwtProvider.parseUserId(tampered)).isEmpty();
    }

    @Test
    @DisplayName("형식이 잘못된 토큰은 예외 없이 empty를 반환한다")
    void malformed() {
        JwtProvider jwtProvider = provider(SECRET, NOW);

        assertThat(jwtProvider.parseUserId("not-a-jwt")).isEmpty();
        assertThat(jwtProvider.parseUserId("")).isEmpty();
    }

    @Test
    @DisplayName("secret이 32바이트보다 짧으면 생성 시점에 실패한다")
    void shortSecret() {
        assertThatThrownBy(() -> provider("CHANGE_ME", NOW))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32바이트");
    }
}
