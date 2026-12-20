package com.goingon.reketbackend.global.security.jwt;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(Testcontainers)로 Access 토큰 블랙리스트를 검증한다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AccessTokenBlacklistTest {

    @Autowired
    private AccessTokenBlacklist blacklist;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private Clock clock;

    @Test
    @DisplayName("등록한 토큰 ID는 contains가 true이고, TTL은 토큰의 남은 유효 시간이다")
    void addWithRemainingTtl() {
        String tokenId = UUID.randomUUID().toString();
        blacklist.add(new AccessTokenClaims(7L, tokenId, clock.instant().plus(Duration.ofMinutes(20))));

        assertThat(blacklist.contains(tokenId)).isTrue();
        Long ttl = redisTemplate.getExpire(AccessTokenBlacklist.key(tokenId), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(20L * 60 - 5, 20L * 60);
    }

    @Test
    @DisplayName("등록하지 않은 토큰 ID는 false")
    void notBlacklisted() {
        assertThat(blacklist.contains(UUID.randomUUID().toString())).isFalse();
    }

    @Test
    @DisplayName("이미 만료된 토큰은 등록하지 않는다")
    void skipExpired() {
        String tokenId = UUID.randomUUID().toString();
        blacklist.add(new AccessTokenClaims(7L, tokenId, clock.instant().minusSeconds(1)));

        assertThat(blacklist.contains(tokenId)).isFalse();
    }
}
