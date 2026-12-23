package com.goingon.reketbackend.global.security.jwt;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Access 토큰 블랙리스트 (Redis). JWT 필터가 요청마다 확인하므로 등록 즉시 401이 된다.
 * <ul>
 *     <li>토큰 하나(로그아웃): {@code blacklist:access:{jti} = 1}, TTL = 그 토큰의 남은 유효 시간</li>
 *     <li>사용자 전체(회원 탈퇴): {@code blacklist:user:{userId} = 1}, TTL = Access 유효 기간.
 *         그동안 발급된 그 사용자의 모든 Access 토큰(다른 기기 포함)을 거절한다. 탈퇴 후에는 로그인·재발급이 안 되므로
 *         유효 기간이 지나면 남은 토큰이 없다.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AccessTokenBlacklist {

    private static final String KEY_PREFIX = "blacklist:access:";
    private static final String USER_KEY_PREFIX = "blacklist:user:";

    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final JwtProperties jwtProperties;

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

    /**
     * 사용자의 모든 Access 토큰을 Access 유효 기간 동안 거절한다. (회원 탈퇴)
     */
    public void addUser(Long userId) {
        redisTemplate.opsForValue().set(userKey(userId), "1", jwtProperties.accessTokenExpiration());
    }

    public boolean contains(String tokenId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key(tokenId)));
    }

    /**
     * 이 토큰이 막혔는지(토큰 단위 또는 사용자 전체). Redis 왕복 한 번(EXISTS 키 2개)으로 확인한다.
     */
    public boolean isBlocked(AccessTokenClaims claims) {
        Long existing = redisTemplate.countExistingKeys(List.of(key(claims.tokenId()), userKey(claims.userId())));
        return existing != null && existing > 0;
    }

    static String key(String tokenId) {
        return KEY_PREFIX + tokenId;
    }

    static String userKey(Long userId) {
        return USER_KEY_PREFIX + userId;
    }
}
