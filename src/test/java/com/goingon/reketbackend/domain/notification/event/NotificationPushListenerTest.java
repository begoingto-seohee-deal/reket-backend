package com.goingon.reketbackend.domain.notification.event;

import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.entity.NotificationType;
import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 커밋 후 전송 리스너 (#90): 전송은 알림 전용 실행기에서 하고, 큐 초과·전송 실패를 밖으로 던지지 않는다.
 * 실행기는 작업을 모아 두는 가짜를 써서 언제 실행할지 테스트가 정한다.
 */
class NotificationPushListenerTest {

    private final NotificationPusher notificationPusher = mock(NotificationPusher.class);
    private final List<Runnable> tasks = new ArrayList<>();
    private boolean rejectAll;
    private final TaskExecutor executor = task -> {
        if (rejectAll) {
            throw new TaskRejectedException("full");
        }
        tasks.add(task);
    };
    private final NotificationPushListener listener = new NotificationPushListener(notificationPusher, executor);

    private final NotificationResponse notification = new NotificationResponse(10L,
            NotificationType.ALLOCATION_RESERVED, "제목", "내용", "/mypage", 5L, false, null,
            LocalDateTime.of(2026, 12, 23, 10, 0));

    @Test
    @DisplayName("커밋된 알림은 커밋한 스레드에서 바로 보내지 않고 전송 실행기에 넘긴다 (배정 스레드가 전송을 기다리지 않음)")
    void handsOffToExecutor() {
        listener.onCreated(new NotificationCreatedEvent(1L, notification));

        verifyNoInteractions(notificationPusher);
        assertThat(tasks).hasSize(1);

        tasks.getFirst().run();
        verify(notificationPusher).push(1L, notification);
    }

    @Test
    @DisplayName("전송 큐가 가득 차면 예외 없이 건너뛴다 (알림은 DB에 남아 목록·재연결로 확인)")
    void rejectedIsSkipped() {
        rejectAll = true;

        assertThatCode(() -> listener.onCreated(new NotificationCreatedEvent(1L, notification)))
                .doesNotThrowAnyException();
        verifyNoInteractions(notificationPusher);
    }

    @Test
    @DisplayName("전송에 실패해도 예외를 밖으로 던지지 않는다")
    void pushFailureIsSwallowed() {
        willThrow(new IllegalStateException("broken")).given(notificationPusher).push(anyLong(), any());
        listener.onCreated(new NotificationCreatedEvent(1L, notification));

        assertThatCode(() -> tasks.getFirst().run()).doesNotThrowAnyException();
    }
}
