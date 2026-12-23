package com.goingon.reketbackend.domain.notification.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTest {

    @Test
    @DisplayName("배정 알림은 상품명, 수량, 구매 확정 기한을 안내하고 마이페이지로 이동한다 (POL-ALC-007)")
    void allocationReserved() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 23, 9, 5);

        Notification notification = Notification.allocationReserved(
                1L, 10L, "딸기 모찌", 2, createdAt.plusHours(3), createdAt);

        assertThat(notification.getUserId()).isEqualTo(1L);
        assertThat(notification.getAllocationId()).isEqualTo(10L);
        assertThat(notification.getType()).isEqualTo(NotificationType.ALLOCATION_RESERVED);
        assertThat(notification.getTitle()).isEqualTo("대기하던 상품이 배정되었어요");
        assertThat(notification.getContent()).isEqualTo("딸기 모찌 2개가 배정되었어요. 12월 23일 12:05까지 구매를 확정해 주세요.");
        assertThat(notification.getTargetUrl()).isEqualTo("/mypage");
        assertThat(notification.getReadAt()).isNull();
        assertThat(notification.getCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("처음 읽을 때만 읽은 시각을 남기고, 다시 읽으면 false를 돌려주고 시각을 유지한다")
    void markReadOnlyOnce() {
        LocalDateTime createdAt = LocalDateTime.of(2026, 12, 23, 9, 0);
        Notification notification = Notification.allocationReserved(
                1L, 10L, "딸기 모찌", 1, createdAt.plusHours(3), createdAt);

        assertThat(notification.markRead(createdAt.plusMinutes(1))).isTrue();
        assertThat(notification.markRead(createdAt.plusMinutes(2))).isFalse();

        assertThat(notification.isRead()).isTrue();
        assertThat(notification.getReadAt()).isEqualTo(createdAt.plusMinutes(1));
        assertThat(notification.isOwnedBy(1L)).isTrue();
        assertThat(notification.isOwnedBy(2L)).isFalse();
    }
}
