package com.goingon.reketbackend.global.security.jwt;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/**
 * 로그아웃한 Access 토큰 블랙리스트 (Redis).
 * {@code blacklist:access:{jti} = 1}, TTL = 토큰의 남은 유효 시간. 토큰이 만료되면 Redis가 자동으로 지운다.
 * JWT 필터가 요청마다 확인하므로 로그아웃 즉시 그 Access 토큰은 401이 된다.
 */
@Component
@RequiredArgsConstructor
public class AccessTokenBlacklist {

    private static final String KEY_PREFIX = "blacklist:access:";

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;

    /**
     * 남은 유효 시간만큼 등록한다. 이미 만료된 토큰은 등록할 필요가 없다.
     */
    public void add(AccessTokenClaims claims) {
        Duration remaining = Duration.between(clock.instant(), claims.expiresAt());
        if (remaining.isNegative() || remaining.isZero()) {
            return;
        }
        redisTemplate.opsForValue().set(key(claims.tokenId()), "1", remaining);
    }

    public boolean contains(String tokenId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key(tokenId)));
    }

    static String key(String tokenId) {
        return KEY_PREFIX + tokenId;
    }
}
