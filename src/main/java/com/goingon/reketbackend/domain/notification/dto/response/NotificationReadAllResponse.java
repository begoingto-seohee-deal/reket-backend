package com.goingon.reketbackend.domain.notification.dto.response;

/**
 * @param readCount 이번 요청으로 새로 읽음 처리된 알림 수. 이미 모두 읽었으면 0
 */
public record NotificationReadAllResponse(int readCount) {
}
