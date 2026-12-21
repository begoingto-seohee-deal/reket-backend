package com.goingon.reketbackend.global.security.jwt;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Refresh 토큰 저장소 (Redis).
 * <ul>
 *     <li>토큰은 의미 없는 무작위 문자열이고, 로그인마다 새로 발급한다. (기기별 다중 로그인 허용)</li>
 *     <li>Redis에는 원문이 아닌 SHA-256 해시를 키로 저장한다: {@code refresh:{hash} = userId}, TTL = 유효 기간</li>
 *     <li>재발급 시 {@link #consume}으로 꺼내면서 삭제한다(GETDEL). 같은 토큰으로 동시에 요청해도 한 번만 성공한다.</li>
 * </ul>
 */
@Component
public class RefreshTokenStore {

    private static final String KEY_PREFIX = "refresh:";
    private static final int TOKEN_BYTES = 32;

    private final StringRedisTemplate redisTemplate;
    private final Duration ttl;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenStore(StringRedisTemplate redisTemplate, JwtProperties properties) {
        Duration ttl = properties.refreshTokenExpiration();
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalStateException("jwt.refresh-token-expiration은 0보다 커야 합니다.");
        }
        this.redisTemplate = redisTemplate;
        this.ttl = ttl;
    }

    /**
     * 새 Refresh 토큰을 만들어 저장하고 원문을 돌려준다.
     */
    public String issue(Long userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        redisTemplate.opsForValue().set(key(token), String.valueOf(userId), ttl);
        return token;
    }

    /**
     * 토큰을 꺼내면서 삭제한다(rotation). 없거나 만료·이미 사용된 토큰이면 empty.
     */
    public Optional<Long> consume(String token) {
        String userId = redisTemplate.opsForValue().getAndDelete(key(token));
        return Optional.ofNullable(userId).map(Long::valueOf);
    }

    /**
     * 로그아웃. 없는 토큰이어도 예외 없이 끝낸다.
     */
    public void revoke(String token) {
        redisTemplate.delete(key(token));
    }

    public long getExpirationSeconds() {
        return ttl.toSeconds();
    }

    static String key(String token) {
        return KEY_PREFIX + sha256(token);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
