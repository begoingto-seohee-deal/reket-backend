package com.goingon.reketbackend.global.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * Access 토큰 발급과 검증. subject에 userId만 담는다.
 * 현재 시각은 주입받은 Clock 기준이다.
 */
@Slf4j
@Component
public class JwtProvider {

    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration accessTokenExpiration;
    private final Clock clock;
    private final JwtParser parser;

    public JwtProvider(JwtProperties properties, Clock clock) {
        if (properties.secret() == null
                || properties.secret().getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("jwt.secret(JWT_SECRET)은 " + MIN_SECRET_BYTES + "바이트 이상이어야 합니다.");
        }
        if (properties.accessTokenExpiration() == null
                || properties.accessTokenExpiration().isNegative()
                || properties.accessTokenExpiration().isZero()) {
            throw new IllegalStateException("jwt.access-token-expiration은 0보다 커야 합니다.");
        }

        this.key = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
        this.accessTokenExpiration = properties.accessTokenExpiration();
        this.clock = clock;
        this.parser = Jwts.parser()
                .verifyWith(key)
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    public String createAccessToken(Long userId) {
        Instant now = clock.instant();

        return Jwts.builder()
                .id(UUID.randomUUID().toString())   // jti: 블랙리스트 키
                .subject(String.valueOf(userId))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenExpiration)))
                .signWith(key)
                .compact();
    }

    /**
     * 서명과 만료를 검증하고 userId를 꺼낸다. 유효하지 않으면 empty.
     */
    public Optional<Long> parseUserId(String token) {
        return parse(token).map(AccessTokenClaims::userId);
    }

    /**
     * 서명과 만료를 검증하고 userId, 토큰 ID(jti), 만료 시각을 꺼낸다. 유효하지 않으면 empty.
     */
    public Optional<AccessTokenClaims> parse(String token) {
        try {
            Claims claims = parser.parseSignedClaims(token).getPayload();
            if (claims.getId() == null) {
                return Optional.empty();
            }
            return Optional.of(new AccessTokenClaims(
                    Long.valueOf(claims.getSubject()),
                    claims.getId(),
                    claims.getExpiration().toInstant()
            ));
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("유효하지 않은 JWT: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public long getAccessTokenExpirationSeconds() {
        return accessTokenExpiration.toSeconds();
    }
}
