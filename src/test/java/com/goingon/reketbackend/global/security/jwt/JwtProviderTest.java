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

    @Test
    @DisplayName("발급할 때마다 고유 토큰 ID(jti)를 넣고, parse로 userId·jti·만료 시각을 꺼낸다")
    void parseClaims() {
        JwtProvider jwtProvider = provider(SECRET, NOW);
        String first = jwtProvider.createAccessToken(7L);
        String second = jwtProvider.createAccessToken(7L);

        AccessTokenClaims claims = jwtProvider.parse(first).orElseThrow();
        assertThat(claims.userId()).isEqualTo(7L);
        assertThat(claims.tokenId()).isNotBlank();
        assertThat(claims.expiresAt()).isEqualTo(NOW.plus(EXPIRATION));
        assertThat(jwtProvider.parse(second).orElseThrow().tokenId()).isNotEqualTo(claims.tokenId());
    }

    @Test
    @DisplayName("토큰 ID(jti)가 없는 토큰은 블랙리스트로 막을 수 없으므로 거부한다")
    void rejectTokenWithoutId() {
        String withoutId = io.jsonwebtoken.Jwts.builder()
                .subject("7")
                .expiration(java.util.Date.from(NOW.plus(EXPIRATION)))
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThat(provider(SECRET, NOW).parse(withoutId)).isEmpty();
    }
}
