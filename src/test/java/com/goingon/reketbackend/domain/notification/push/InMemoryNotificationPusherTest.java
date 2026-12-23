package com.goingon.reketbackend.domain.notification.push;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.entity.NotificationType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class InMemoryNotificationPusherTest {

    private final InMemoryNotificationPusher pusher = new InMemoryNotificationPusher();

    @Test
    @DisplayName("사용자마다 여러 연결(탭·기기)을 보관하고, 사용자끼리는 섞이지 않는다")
    void connectionsPerUser() {
        pusher.connect(1L);
        pusher.connect(1L);
        pusher.connect(2L);

        assertThat(pusher.connectionCount(1L)).isEqualTo(2);
        assertThat(pusher.connectionCount(2L)).isEqualTo(1);
        assertThat(pusher.connectionCount(3L)).isZero();
    }

    @Test
    @DisplayName("사용자당 연결이 최대 개수를 넘으면 가장 오래된 연결을 닫는다")
    void evictOldestOverLimit() {
        List<SseEmitter> emitters = new ArrayList<>();
        for (int i = 0; i <= InMemoryNotificationPusher.MAX_CONNECTIONS_PER_USER; i++) {
            emitters.add(pusher.connect(1L));
        }

        assertThat(pusher.connectionCount(1L)).isEqualTo(InMemoryNotificationPusher.MAX_CONNECTIONS_PER_USER);
        // 닫힌 연결에 다시 보내면 IllegalStateException (이미 complete된 emitter)
        assertThatCode(() -> emitters.get(0).send("x")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("연결이 없는 사용자에게 보내거나 heartbeat를 보내도 예외가 나지 않는다")
    void pushWithoutConnection() {
        assertThatCode(() -> pusher.push(1L, notification(10L))).doesNotThrowAnyException();
        assertThatCode(pusher::heartbeat).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("이미 끝난 연결에 보내면 그 연결을 목록에서 빼고, 나머지 연결에는 계속 보낸다")
    void removeBrokenConnection() {
        SseEmitter broken = pusher.connect(1L);
        pusher.connect(1L);
        broken.complete();   // 비동기 처리 전이라 완료 콜백 없이 상태만 끝난 연결

        pusher.push(1L, notification(10L));

        assertThat(pusher.connectionCount(1L)).isEqualTo(1);
    }

    @Test
    @DisplayName("마지막 연결 정리와 새 연결이 동시에 일어나도 새 연결은 항상 목록에 남는다 (PR #69 리뷰: 새로고침 경쟁)")
    void connectSurvivesConcurrentRemove() throws Exception {
        int rounds = 20_000;
        CyclicBarrier barrier = new CyclicBarrier(2);
        AtomicInteger lost = new AtomicInteger();
        for (int round = 0; round < rounds; round++) {
            long userId = round;
            SseEmitter previous = pusher.connect(userId);
            SseEmitter[] next = new SseEmitter[1];
            Thread closer = new Thread(() -> {
                awaitQuietly(barrier);
                pusher.remove(userId, previous);   // 이전 연결 정리 (목록이 비면 맵에서 빠짐)
            });
            closer.start();
            awaitQuietly(barrier);
            next[0] = pusher.connect(userId);      // 새로고침으로 다시 연결
            closer.join();
            if (!pusher.isRegistered(userId, next[0])) {
                lost.incrementAndGet();
            }
        }
        assertThat(lost.get()).as("목록에서 사라진 새 연결 수").isZero();
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static NotificationResponse notification(Long id) {
        return new NotificationResponse(id, NotificationType.ALLOCATION_RESERVED, "제목", "내용", "/mypage", null,
                false, null, LocalDateTime.of(2026, 12, 23, 10, 0));
    }
}
