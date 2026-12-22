package com.goingon.reketbackend.domain.notification.dto.response;

import com.goingon.reketbackend.domain.notification.entity.Notification;
import com.goingon.reketbackend.domain.notification.entity.NotificationType;

import java.time.LocalDateTime;

/**
 * @param allocationId 배정 알림이면 배정 ID, 아니면 null
 * @param targetUrl    눌렀을 때 이동할 프론트 경로. 없으면 null
 * @param read         읽었으면 true
 * @param readAt       처음 읽은 시각. 안 읽었으면 null
 */
public record NotificationResponse(
        Long notificationId,
        NotificationType type,
        String title,
        String content,
        String targetUrl,
        Long allocationId,
        boolean read,
        LocalDateTime readAt,
        LocalDateTime createdAt
) {

    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getNotificationId(),
                notification.getType(),
                notification.getTitle(),
                notification.getContent(),
                notification.getTargetUrl(),
                notification.getAllocationId(),
                notification.isRead(),
                notification.getReadAt(),
                notification.getCreatedAt()
        );
    }
}
