package com.goingon.reketbackend.domain.notification.scheduler;

import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * SSE heartbeat. 끊긴 연결을 찾아 정리하고, 프록시(Nginx 등)가 유휴 연결을 끊지 않게 한다.
 * 프록시 기본 유휴 시간(60초)보다 짧게 보낸다.
 */
@Component
@RequiredArgsConstructor
public class SseHeartbeatScheduler {

    private final NotificationPusher notificationPusher;

    @Scheduled(fixedDelay = 25_000)
    public void heartbeat() {
        notificationPusher.heartbeat();
    }
}
