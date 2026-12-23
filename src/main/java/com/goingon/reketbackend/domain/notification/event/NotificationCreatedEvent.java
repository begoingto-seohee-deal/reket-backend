package com.goingon.reketbackend.domain.notification.event;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;

/**
 * 알림이 저장됐다. 저장한 트랜잭션이 커밋된 뒤에만 실시간 전송한다. (롤백되면 보내지 않는다)
 */
public record NotificationCreatedEvent(Long userId, NotificationResponse notification) {
}
