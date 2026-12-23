package com.goingon.reketbackend.domain.notification.push;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 서버 메모리에 SSE 연결을 보관하는 구현. 서버 한 대 기준이다.
 * <p>
 * 사용자당 연결은 최대 {@link #MAX_CONNECTIONS_PER_USER}개(여러 탭·기기). 넘으면 가장 오래된 연결을 닫는다.
 * 보내다 실패한 연결은 바로 목록에서 뺀다. 전송은 짧은 쓰기라 호출한 스레드에서 바로 한다.
 */
@Slf4j
@Component
public class InMemoryNotificationPusher implements NotificationPusher {

    /** 연결 유지 시간. 지나면 클라이언트가 Last-Event-ID로 다시 연결한다. */
    static final Duration TIMEOUT = Duration.ofMinutes(30);
    static final int MAX_CONNECTIONS_PER_USER = 5;
    static final String EVENT_NOTIFICATION = "notification";
    static final String EVENT_CONNECTED = "connected";

    private final Map<Long, List<SseEmitter>> connections = new ConcurrentHashMap<>();

    @Override
    public SseEmitter connect(Long userId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT.toMillis());
        // 목록 꺼내기와 추가를 compute 한 번 안에서 한다. 따로 하면 그 사이 remove()가 마지막 연결을 지우며 목록을
        // 맵에서 빼고, 새 연결은 버려진 목록에 들어가 알림·heartbeat를 못 받는다(PR #69 리뷰, 새로고침 시 재현).
        List<SseEmitter> evicted = new ArrayList<>();
        connections.compute(userId, (id, current) -> {
            List<SseEmitter> userConnections = current == null ? new CopyOnWriteArrayList<>() : current;
            userConnections.add(emitter);
            while (userConnections.size() > MAX_CONNECTIONS_PER_USER) {
                evicted.add(userConnections.remove(0));
            }
            return userConnections;
        });
        evicted.forEach(SseEmitter::complete);   // 맵 잠금 밖에서 닫는다 (완료 콜백이 remove를 부를 수 있음)
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> {
            // 직접 정상 종료해야 시간 초과가 예외(AsyncRequestTimeoutException)로 번지지 않는다
            remove(userId, emitter);
            emitter.complete();
        });
        emitter.onError(e -> remove(userId, emitter));
        // 첫 바이트를 바로 보내 응답 헤더를 내보낸다 (프록시·브라우저가 연결 성공을 바로 알 수 있게)
        send(userId, emitter, SseEmitter.event().name(EVENT_CONNECTED).data("connected"));
        return emitter;
    }

    @Override
    public void replay(Long userId, SseEmitter emitter, List<NotificationResponse> missed) {
        for (NotificationResponse notification : missed) {
            send(userId, emitter, notificationEvent(notification));
        }
    }

    @Override
    public void push(Long userId, NotificationResponse notification) {
        for (SseEmitter emitter : connections.getOrDefault(userId, List.of())) {
            send(userId, emitter, notificationEvent(notification));
        }
    }

    @Override
    public void heartbeat() {
        connections.forEach((userId, userConnections) -> {
            for (SseEmitter emitter : userConnections) {
                send(userId, emitter, SseEmitter.event().comment("heartbeat"));
            }
        });
    }

    private static SseEmitter.SseEventBuilder notificationEvent(NotificationResponse notification) {
        return SseEmitter.event()
                .id(String.valueOf(notification.notificationId()))
                .name(EVENT_NOTIFICATION)
                .data(notification, MediaType.APPLICATION_JSON);
    }

    int connectionCount(Long userId) {
        return connections.getOrDefault(userId, List.of()).size();
    }

    boolean isRegistered(Long userId, SseEmitter emitter) {
        return connections.getOrDefault(userId, List.of()).contains(emitter);
    }

    private void send(Long userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            // 클라이언트가 떠났거나 이미 끝난 연결. 정리하고 다음 연결로 넘어간다.
            log.debug("SSE 전송 실패로 연결 정리 userId={}: {}", userId, e.getMessage());
            remove(userId, emitter);
            emitter.completeWithError(e);
        }
    }

    void remove(Long userId, SseEmitter emitter) {
        connections.computeIfPresent(userId, (id, userConnections) -> {
            userConnections.remove(emitter);
            return userConnections.isEmpty() ? null : userConnections;
        });
    }
}
