package com.goingon.reketbackend.domain.notification.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 사용자 알림 한 건. 저장 시점에 제목·내용을 완성해 두고, 읽으면 read_at을 채운다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    /** 배정 알림의 이동 경로. 마이페이지에서 배정 목록을 보여 준다. */
    static final String ALLOCATION_TARGET_URL = "/mypage";

    private static final DateTimeFormatter DEADLINE_FORMAT = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    private Long notificationId;
    private Long userId;
    private Long allocationId;
    private NotificationType type;
    private String title;
    private String content;
    private String targetUrl;
    private LocalDateTime readAt;
    private LocalDateTime createdAt;

    private Notification(Long userId, Long allocationId, NotificationType type, String title, String content,
                         String targetUrl, LocalDateTime createdAt) {
        this.userId = userId;
        this.allocationId = allocationId;
        this.type = type;
        this.title = title;
        this.content = content;
        this.targetUrl = targetUrl;
        this.createdAt = createdAt;
    }

    public boolean isRead() {
        return readAt != null;
    }

    public boolean isOwnedBy(Long userId) {
        return this.userId.equals(userId);
    }

    /**
     * 처음 읽을 때만 읽은 시각을 남긴다. 이미 읽었으면 false를 돌려주고 시각을 바꾸지 않는다.
     */
    public boolean markRead(LocalDateTime readAt) {
        if (isRead()) {
            return false;
        }
        this.readAt = readAt;
        return true;
    }

    /**
     * 취소 재고 배정 알림. 배정된 상품, 수량, 구매 확정 기한을 안내한다. (POL-ALC-007)
     */
    public static Notification allocationReserved(Long userId, Long allocationId, String productName, int quantity,
                                                  LocalDateTime expiresAt, LocalDateTime createdAt) {
        String content = "%s %d개가 배정되었어요. %s까지 구매를 확정해 주세요."
                .formatted(productName, quantity, expiresAt.format(DEADLINE_FORMAT));
        return new Notification(userId, allocationId, NotificationType.ALLOCATION_RESERVED,
                "대기하던 상품이 배정되었어요", content, ALLOCATION_TARGET_URL, createdAt);
    }
}
