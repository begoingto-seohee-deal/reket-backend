package com.goingon.reketbackend.global.security.jwt;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(Testcontainers)로 Refresh 토큰 저장·사용·삭제를 검증한다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RefreshTokenStoreTest {

    @Autowired
    private RefreshTokenStore refreshTokenStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    @DisplayName("원문이 아닌 해시를 키로 userId를 저장하고 TTL은 7일이다")
    void issueStoresHashedKeyWithTtl() {
        String token = refreshTokenStore.issue(7L);

        assertThat(redisTemplate.hasKey("refresh:" + token)).isFalse();
        String key = RefreshTokenStore.key(token);
        assertThat(redisTemplate.opsForValue().get(key)).isEqualTo("7");
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        assertThat(ttl).isBetween(7L * 24 * 3600 - 60, 7L * 24 * 3600);
        assertThat(refreshTokenStore.getExpirationSeconds()).isEqualTo(7L * 24 * 3600);
    }

    @Test
    @DisplayName("로그인마다 다른 토큰을 발급한다 (기기별 다중 로그인)")
    void issueDifferentTokensPerLogin() {
        String first = refreshTokenStore.issue(7L);
        String second = refreshTokenStore.issue(7L);

        assertThat(first).isNotEqualTo(second);
        assertThat(refreshTokenStore.consume(first)).contains(7L);
        assertThat(refreshTokenStore.consume(second)).contains(7L);
    }

    @Test
    @DisplayName("consume은 한 번만 성공하고, 그다음부터는 empty")
    void consumeOnlyOnce() {
        String token = refreshTokenStore.issue(7L);

        assertThat(refreshTokenStore.consume(token)).contains(7L);
        assertThat(refreshTokenStore.consume(token)).isEmpty();
        assertThat(redisTemplate.hasKey(RefreshTokenStore.key(token))).isFalse();
    }

    @Test
    @DisplayName("revoke 후에는 사용할 수 없고, 없는 토큰을 revoke해도 예외가 없다")
    void revoke() {
        String token = refreshTokenStore.issue(7L);

        refreshTokenStore.revoke(token);
        refreshTokenStore.revoke(token);
        refreshTokenStore.revoke("never-issued");

        assertThat(refreshTokenStore.consume(token)).isEmpty();
    }

    @Test
    @DisplayName("같은 토큰으로 동시에 20번 재발급을 시도해도 정확히 1번만 성공한다 (GETDEL)")
    void concurrentConsumeSucceedsOnce() throws Exception {
        String token = refreshTokenStore.issue(7L);
        int threads = 20;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Optional<Long>>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Callable<Optional<Long>> task = () -> {
                ready.countDown();
                start.await();
                return refreshTokenStore.consume(token);
            };
            results.add(executor.submit(task));
        }
        ready.await();
        start.countDown();

        int success = 0;
        for (Future<Optional<Long>> result : results) {
            if (result.get(10, TimeUnit.SECONDS).isPresent()) {
                success++;
            }
        }
        executor.shutdown();

        assertThat(success).isEqualTo(1);
    }
}
