package com.goingon.reketbackend.domain.ai.store;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 사용자별 하루 AI 호출 횟수. 키: ai:usage:{날짜}:{userId}
 */
@Component
@RequiredArgsConstructor
public class AiUsageStore {

    private static final String KEY_FORMAT = "ai:usage:%s:%d";
    // 날짜가 키에 있어 하루가 지나면 새로 센다. TTL은 지난 키를 지우는 용도다.
    private static final Duration KEY_TTL = Duration.ofDays(2);

    private final StringRedisTemplate redisTemplate;

    /**
     * 한 번 늘리고 늘린 뒤의 횟수를 돌려준다. INCR이 원자적이라 동시에 눌러도 한도를 넘겨 통과하지 않는다.
     */
    public long increase(LocalDate date, Long userId) {
        String key = KEY_FORMAT.formatted(date, userId);
        Long count = redisTemplate.opsForValue().increment(key);
        redisTemplate.expire(key, KEY_TTL);
        return count == null ? 0 : count;
    }
}
