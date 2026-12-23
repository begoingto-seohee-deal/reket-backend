package com.goingon.reketbackend.domain.notification.push;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 접속 중인 사용자에게 알림을 실시간으로 보낸다 (5.6.6).
 * <p>
 * 지금 구현은 서버 메모리에 연결을 보관한다({@link InMemoryNotificationPusher}). 서버가 여러 대가 되면 알림을 만든 서버와
 * 사용자가 연결된 서버가 다를 수 있으므로, Redis Pub/Sub으로 모든 서버에 전달하는 구현으로 바꾼다. (고도화 플랜, 회의록 2026-12-23)
 */
public interface NotificationPusher {

    /**
     * 사용자의 새 연결을 등록하고 돌려준다. 연결 직후 "connected" 이벤트를 보내 응답을 바로 시작한다.
     * 연결이 끊기거나 시간이 지나면 스스로 정리된다.
     */
    SseEmitter connect(Long userId);

    /**
     * 방금 연결한 한 곳에만 놓친 알림을 오래된 순서로 보낸다. (재연결 시 Last-Event-ID 이후 알림)
     */
    void replay(Long userId, SseEmitter emitter, List<NotificationResponse> missed);

    /**
     * 사용자의 모든 연결(여러 탭·기기)에 알림을 보낸다. 연결이 없으면 아무것도 하지 않는다.
     * 이벤트 ID는 notificationId라서, 재연결한 클라이언트가 Last-Event-ID로 놓친 알림을 요청할 수 있다.
     */
    void push(Long userId, NotificationResponse notification);

    /**
     * 모든 연결에 heartbeat를 보내 끊긴 연결을 정리한다. 프록시의 유휴 연결 종료도 막는다.
     */
    void heartbeat();
}
