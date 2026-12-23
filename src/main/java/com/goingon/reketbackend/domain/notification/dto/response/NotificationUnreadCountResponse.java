package com.goingon.reketbackend.domain.notification.dto.response;

/**
 * @param count 안 읽은 알림 수 (헤더 배지)
 */
public record NotificationUnreadCountResponse(long count) {
}
