package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.domain.notification.dto.request.NotificationSearchRequest;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationReadAllResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationUnreadCountResponse;
import com.goingon.reketbackend.domain.notification.entity.Notification;
import com.goingon.reketbackend.domain.notification.event.NotificationCreatedEvent;
import com.goingon.reketbackend.domain.notification.exception.NotificationErrorCode;
import com.goingon.reketbackend.domain.notification.mapper.NotificationMapper;
import com.goingon.reketbackend.domain.notification.push.NotificationPusher;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    /** 재연결 시 한 번에 다시 보내는 최대 개수. 넘으면 최신 알림을 남기고 오래된 것은 목록 조회로 본다. */
    static final int REPLAY_LIMIT = 100;

    private final NotificationMapper notificationMapper;
    private final NotificationPusher notificationPusher;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void createAllocationReserved(AllocationReservedNotice notice) {
        Notification notification = Notification.allocationReserved(notice.userId(), notice.allocationId(),
                notice.productName(), notice.quantity(), notice.expiresAt(), LocalDateTime.now(clock));
        notificationMapper.insert(notification);
        // 커밋 후 실시간 전송 (NotificationPushListener). 롤백되면 보내지 않는다.
        eventPublisher.publishEvent(new NotificationCreatedEvent(notice.userId(), NotificationResponse.from(notification)));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> getMyNotifications(Long userId, NotificationSearchRequest request) {
        List<NotificationResponse> content = notificationMapper
                .findAllByUserId(userId, request.offset(), request.size())
                .stream()
                .map(NotificationResponse::from)
                .toList();
        long totalElements = notificationMapper.countByUserId(userId);
        return PageResponse.of(content, request.page(), request.size(), totalElements);
    }

    @Override
    @Transactional
    public NotificationResponse read(Long userId, Long notificationId) {
        // 잠금 읽기: 동시에 온 읽음 요청은 여기서 기다렸다가 먼저 읽은 시각을 본다
        Notification notification = notificationMapper.findByIdForUpdate(notificationId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.NOTIFICATION_NOT_FOUND));
        if (!notification.isOwnedBy(userId)) {
            throw new BusinessException(NotificationErrorCode.NOTIFICATION_ACCESS_DENIED);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (notification.markRead(now) && notificationMapper.markRead(notificationId, now) != 1) {
            throw new IllegalStateException("잠금 아래에서 알림 읽음 상태가 바뀌었습니다. notificationId=" + notificationId);
        }
        return NotificationResponse.from(notification);
    }

    @Override
    @Transactional(readOnly = true)
    public NotificationUnreadCountResponse getUnreadCount(Long userId) {
        return new NotificationUnreadCountResponse(notificationMapper.countUnreadByUserId(userId));
    }

    @Override
    @Transactional
    public NotificationReadAllResponse readAll(Long userId) {
        // 조건부 UPDATE 한 번. 단건 읽음이 잠근 행은 기다렸다가 read_at IS NULL을 다시 확인하므로 시각을 덮어쓰지 않는다
        return new NotificationReadAllResponse(notificationMapper.markAllRead(userId, LocalDateTime.now(clock)));
    }

    @Override
    public SseEmitter subscribe(Long userId, Long lastEventId) {
        // 트랜잭션 없이 처리한다. 연결이 열려 있는 동안 DB 커넥션을 잡지 않기 위해서다.
        SseEmitter emitter = notificationPusher.connect(userId);
        if (lastEventId != null) {
            // 최신 REPLAY_LIMIT개를 최신순으로 받아, 오래된 순서로 뒤집어 보낸다
            List<NotificationResponse> missed = notificationMapper
                    .findLatestByUserIdAfter(userId, lastEventId, REPLAY_LIMIT)
                    .reversed()
                    .stream()
                    .map(NotificationResponse::from)
                    .toList();
            notificationPusher.replay(userId, emitter, missed);
        }
        return emitter;
    }
}
