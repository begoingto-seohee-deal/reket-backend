package com.goingon.reketbackend.domain.notification.event;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.entity.NotificationType;
import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class NotificationPushListenerTest {

    @Mock
    private NotificationPusher notificationPusher;

    @InjectMocks
    private NotificationPushListener listener;

    private final NotificationResponse notification = new NotificationResponse(10L,
            NotificationType.ALLOCATION_RESERVED, "제목", "내용", "/mypage", 5L, false, null,
            LocalDateTime.of(2026, 12, 23, 10, 0));

    @Test
    @DisplayName("커밋된 알림을 그 사용자에게 보낸다")
    void pushes() {
        listener.onCreated(new NotificationCreatedEvent(1L, notification));

        verify(notificationPusher).push(1L, notification);
    }

    @Test
    @DisplayName("전송에 실패해도 예외를 밖으로 던지지 않는다 (알림은 DB에 남아 목록·재연결로 볼 수 있다)")
    void swallowsFailure() {
        willThrow(new IllegalStateException("broken")).given(notificationPusher).push(anyLong(), any());

        assertThatCode(() -> listener.onCreated(new NotificationCreatedEvent(1L, notification)))
                .doesNotThrowAnyException();
    }
}
