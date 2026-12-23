package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.domain.notification.dto.request.NotificationSearchRequest;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.entity.Notification;
import com.goingon.reketbackend.domain.notification.exception.NotificationErrorCode;
import com.goingon.reketbackend.domain.notification.event.NotificationCreatedEvent;
import com.goingon.reketbackend.domain.notification.mapper.NotificationMapper;
import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import com.goingon.reketbackend.domain.notification.service.NotificationService.AllocationReservedNotice;
import com.goingon.reketbackend.global.config.TimeConfig;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class NotificationServiceImplTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 10, 0);
    private static final Long OWNER = 1L;
    private static final Long NOTIFICATION_ID = 100L;

    @Mock
    private NotificationMapper notificationMapper;
    @Mock
    private NotificationPusher notificationPusher;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Spy
    private Clock clock = Clock.fixed(NOW.atZone(TimeConfig.ZONE_ID).toInstant(), TimeConfig.ZONE_ID);

    @InjectMocks
    private NotificationServiceImpl notificationService;

    @Test
    @DisplayName("목록은 page·size로 offset을 계산하고 전체 개수로 다음 페이지 여부를 준다")
    void listPaging() {
        Notification notification = notification(null);
        given(notificationMapper.findAllByUserId(OWNER, 20L, 10)).willReturn(List.of(notification));
        given(notificationMapper.countByUserId(OWNER)).willReturn(21L);

        PageResponse<NotificationResponse> page =
                notificationService.getMyNotifications(OWNER, new NotificationSearchRequest(3, 10));

        assertThat(page.content()).extracting(NotificationResponse::notificationId).containsExactly(NOTIFICATION_ID);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(page.hasNext()).isFalse();
    }

    @Test
    @DisplayName("안 읽은 알림을 읽으면 현재 시각으로 읽음 처리한다")
    void readFirstTime() {
        given(notificationMapper.findByIdForUpdate(NOTIFICATION_ID)).willReturn(Optional.of(notification(null)));
        given(notificationMapper.markRead(NOTIFICATION_ID, NOW)).willReturn(1);

        NotificationResponse response = notificationService.read(OWNER, NOTIFICATION_ID);

        assertThat(response.read()).isTrue();
        assertThat(response.readAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("이미 읽은 알림은 UPDATE 없이 처음 읽은 시각 그대로 성공한다")
    void readAgain() {
        LocalDateTime firstReadAt = NOW.minusHours(1);
        given(notificationMapper.findByIdForUpdate(NOTIFICATION_ID))
                .willReturn(Optional.of(notification(firstReadAt)));

        NotificationResponse response = notificationService.read(OWNER, NOTIFICATION_ID);

        assertThat(response.readAt()).isEqualTo(firstReadAt);
        verify(notificationMapper, never()).markRead(anyLong(), any());
    }

    @Test
    @DisplayName("남의 알림은 403, 없는 알림은 404이고 읽음 처리하지 않는다")
    void readDenied() {
        given(notificationMapper.findByIdForUpdate(NOTIFICATION_ID)).willReturn(Optional.of(notification(null)));
        given(notificationMapper.findByIdForUpdate(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> notificationService.read(2L, NOTIFICATION_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(NotificationErrorCode.NOTIFICATION_ACCESS_DENIED);
        assertThatThrownBy(() -> notificationService.read(OWNER, 999L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(NotificationErrorCode.NOTIFICATION_NOT_FOUND);
        verify(notificationMapper, never()).markRead(anyLong(), any());
    }

    @Test
    @DisplayName("잠금 아래에서 UPDATE가 0건이면 정합성 오류로 예외를 던진다")
    void readUpdateMismatch() {
        given(notificationMapper.findByIdForUpdate(NOTIFICATION_ID)).willReturn(Optional.of(notification(null)));
        given(notificationMapper.markRead(NOTIFICATION_ID, NOW)).willReturn(0);

        assertThatThrownBy(() -> notificationService.read(OWNER, NOTIFICATION_ID))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("안 읽은 개수는 내 안 읽은 알림 수를 그대로 돌려준다")
    void unreadCount() {
        given(notificationMapper.countUnreadByUserId(OWNER)).willReturn(4L);

        assertThat(notificationService.getUnreadCount(OWNER).count()).isEqualTo(4L);
    }

    @Test
    @DisplayName("전체 읽음은 현재 시각으로 내 안 읽은 알림을 읽음 처리하고 새로 읽은 개수를 준다")
    void readAll() {
        given(notificationMapper.markAllRead(OWNER, NOW)).willReturn(3);

        assertThat(notificationService.readAll(OWNER).readCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("배정 알림을 저장하면 커밋 후 전송용 이벤트를 발행한다 (저장된 ID·내용 포함)")
    void publishesCreatedEvent() {
        willAnswer(invocation -> {
            Notification saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "notificationId", 55L);
            return 1;
        }).given(notificationMapper).insert(any());

        notificationService.createAllocationReserved(
                new AllocationReservedNotice(OWNER, 10L, "딸기 모찌", 2, NOW.plusHours(3)));

        ArgumentCaptor<NotificationCreatedEvent> captor = ArgumentCaptor.forClass(NotificationCreatedEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(OWNER);
        assertThat(captor.getValue().notification().notificationId()).isEqualTo(55L);
        assertThat(captor.getValue().notification().allocationId()).isEqualTo(10L);
        verifyNoInteractions(notificationPusher);   // 커밋 전에는 직접 보내지 않는다
    }

    @Test
    @DisplayName("구독: Last-Event-ID가 없으면 연결만, 있으면 그 뒤 최신 알림을 최대 개수만큼 조회해 오래된 순서로 이 연결에만 보낸다")
    void subscribeReplay() {
        SseEmitter first = new SseEmitter();
        SseEmitter second = new SseEmitter();
        given(notificationPusher.connect(OWNER)).willReturn(first, second);
        // 매퍼는 최신순으로 준다 (102, 101) → 보낼 때는 오래된 순서 (101, 102)
        given(notificationMapper.findLatestByUserIdAfter(OWNER, 40L, NotificationServiceImpl.REPLAY_LIMIT))
                .willReturn(new java.util.ArrayList<>(List.of(notificationWithId(102L), notificationWithId(101L))));

        assertThat(notificationService.subscribe(OWNER, null)).isSameAs(first);
        verify(notificationMapper, never()).findLatestByUserIdAfter(anyLong(), anyLong(), anyInt());

        assertThat(notificationService.subscribe(OWNER, 40L)).isSameAs(second);
        verify(notificationPusher).replay(eq(OWNER), eq(second), argThat(list -> list.size() == 2
                && list.get(0).notificationId().equals(101L) && list.get(1).notificationId().equals(102L)));
    }

    private static Notification notificationWithId(Long id) {
        Notification notification = notification(null);
        ReflectionTestUtils.setField(notification, "notificationId", id);
        return notification;
    }

    private static Notification notification(LocalDateTime readAt) {
        Notification notification = Notification.allocationReserved(
                OWNER, 10L, "딸기 모찌", 1, NOW.plusHours(3), NOW.minusHours(2));
        ReflectionTestUtils.setField(notification, "notificationId", NOTIFICATION_ID);
        ReflectionTestUtils.setField(notification, "readAt", readAt);
        return notification;
    }
}
