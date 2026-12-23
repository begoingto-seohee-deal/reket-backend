package com.goingon.reketbackend.domain.admission.store;

import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 접속 대기열 Redis 저장소 (5.7.1). 판매 이벤트마다 키를 나눈다.
 * <ul>
 *     <li>{@code admission:{eventId}:seq} STRING — 진입 순서 번호. 같은 밀리초에 들어와도 순서가 겹치지 않는다</li>
 *     <li>{@code admission:{eventId}:waiting} ZSET — 대기 줄. member = userId, score = 진입 순서 번호. ZRANK = 앞 사람 수</li>
 *     <li>{@code admission:{eventId}:active} ZSET — 입장한 사람. score = 입장 만료 시각(epoch ms)</li>
 *     <li>{@code admission:{eventId}:seen} ZSET — 대기 중 마지막 확인 시각(epoch ms). 이탈 판단용</li>
 * </ul>
 * 중괄호로 감싼 eventId는 해시 태그라서 Redis Cluster에서도 한 이벤트의 키가 같은 슬롯에 모여 Lua가 함께 다룰 수 있다.
 * 여러 단계를 나눠 부르면 같은 사용자가 두 탭에서 동시에 들어올 때 순서 번호가 두 번 발급되므로 Lua 한 번으로 처리한다.
 * 시각은 앱의 Clock 기준 값을 넘긴다(Redis TIME을 쓰지 않음). 테스트에서 시계를 고정하고 다른 시간 판단과 기준을 맞추기 위해서다.
 */
@Component
@RequiredArgsConstructor
public class AdmissionQueueStore {

    private static final String KEY_PREFIX = "admission:{";

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> ENTER = script("enter.lua");
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STATUS = script("status.lua");
    private static final RedisScript<Long> LEAVE =
            RedisScript.of(new ClassPathResource("redis/admission/leave.lua"), Long.class);

    private final StringRedisTemplate redisTemplate;

    /**
     * 줄에 선다. 이미 입장해 있으면 입장 상태를, 이미 줄에 있으면 처음 순번을 그대로 돌려준다.
     *
     * @param expireAtEpochSecond 이 이벤트 키 전체를 지울 시각
     */
    public QueueState enter(Long eventId, Long userId, long nowMillis, long expireAtEpochSecond) {
        List<?> result = redisTemplate.execute(ENTER,
                List.of(seqKey(eventId), waitingKey(eventId), activeKey(eventId), seenKey(eventId)),
                userId.toString(), Long.toString(nowMillis), Long.toString(expireAtEpochSecond));
        return QueueState.from(result);
    }

    /**
     * 내 상태를 조회한다. 대기 중이면 마지막 확인 시각을 갱신한다. 줄에도 입장 목록에도 없으면 {@link QueueState#notEntered()}.
     */
    public QueueState status(Long eventId, Long userId, long nowMillis) {
        List<?> result = redisTemplate.execute(STATUS,
                List.of(waitingKey(eventId), activeKey(eventId), seenKey(eventId)),
                userId.toString(), Long.toString(nowMillis));
        return QueueState.from(result);
    }

    /**
     * 줄에서 나가거나 입장을 반납한다. 없으면 아무것도 하지 않는다.
     */
    public void leave(Long eventId, Long userId) {
        redisTemplate.execute(LEAVE,
                List.of(waitingKey(eventId), activeKey(eventId), seenKey(eventId)),
                userId.toString());
    }

    static String seqKey(Long eventId) {
        return KEY_PREFIX + eventId + "}:seq";
    }

    static String waitingKey(Long eventId) {
        return KEY_PREFIX + eventId + "}:waiting";
    }

    static String activeKey(Long eventId) {
        return KEY_PREFIX + eventId + "}:active";
    }

    static String seenKey(Long eventId) {
        return KEY_PREFIX + eventId + "}:seen";
    }

    @SuppressWarnings("rawtypes")
    private static RedisScript<List> script(String name) {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("redis/admission/" + name));
        script.setResultType(List.class);
        return script;
    }

    /**
     * Lua 스크립트 결과. 상태가 NOT_ENTERED면 줄에도 입장 목록에도 없다.
     */
    public record QueueState(String status, Long rank, Long waitingCount, Long admittedUntilMillis) {

        static final String WAITING = "WAITING";
        static final String ADMITTED = "ADMITTED";
        static final String NOT_ENTERED = "NOT_ENTERED";

        static QueueState notEntered() {
            return new QueueState(NOT_ENTERED, null, null, null);
        }

        public boolean isWaiting() {
            return WAITING.equals(status);
        }

        public boolean isAdmitted() {
            return ADMITTED.equals(status);
        }

        static QueueState from(List<?> result) {
            if (result == null || result.size() != 4) {
                throw new IllegalStateException("접속 대기열 스크립트 결과가 올바르지 않습니다: " + result);
            }
            return new QueueState(
                    result.get(0).toString(),
                    toLong(result.get(1)),
                    toLong(result.get(2)),
                    toLong(result.get(3)));
        }

        /** 빈 문자열은 값 없음. ZSCORE는 점수를 문자열로 주므로 소수 표기도 받아들인다 */
        private static Long toLong(Object value) {
            String text = value.toString();
            if (text.isEmpty()) {
                return null;
            }
            return (long) Double.parseDouble(text);
        }
    }
}
