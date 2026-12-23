package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.domain.notification.dto.request.NotificationSearchRequest;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationReadAllResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationUnreadCountResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;

public interface NotificationService {

    /**
     * 취소 재고 배정 알림을 저장한다. (NOTI-001, POL-ALC-007)
     * 호출한 배정 트랜잭션에 참여해 DB에 저장만 한다. 배정이 롤백되면 알림도 남지 않는다.
     * 실시간 전송(SSE)은 트랜잭션이 커밋된 뒤에 한다. (transaction-policy: 락 보유 중 외부 호출 금지)
     */
    void createAllocationReserved(AllocationReservedNotice notice);

    /**
     * 내 알림 목록, 최신순. (NOTI-002)
     */
    PageResponse<NotificationResponse> getMyNotifications(Long userId, NotificationSearchRequest request);

    /**
     * 알림 한 건을 읽음 처리한다. 없으면 404, 남의 알림이면 403.
     * 이미 읽은 알림은 그대로 성공하고 처음 읽은 시각을 유지한다(멱등).
     */
    NotificationResponse read(Long userId, Long notificationId);

    /**
     * 안 읽은 알림 수. 헤더 배지용 (WBS 6.21).
     */
    NotificationUnreadCountResponse getUnreadCount(Long userId);

    /**
     * 내 안 읽은 알림을 모두 읽음 처리하고 새로 읽은 개수를 돌려준다.
     * 이미 읽은 알림은 처음 읽은 시각을 유지하고, 다시 보내면 0건으로 성공한다(멱등).
     */
    NotificationReadAllResponse readAll(Long userId);

    /**
     * 실시간 알림 구독 (5.6.6). lastEventId가 있으면(재연결) 그 뒤에 만든 알림을 먼저 보낸다.
     * 놓친 알림이 너무 많으면 최신 알림을 우선해서 최대 개수만 보내고, 그보다 오래된 것은 목록 조회로 본다.
     * 연결을 먼저 등록하고 놓친 알림을 조회하므로, 그 사이에 생긴 알림은 두 번 갈 수 있다. 클라이언트는 이벤트 ID로 거른다.
     */
    SseEmitter subscribe(Long userId, Long lastEventId);

    record AllocationReservedNotice(Long userId, Long allocationId, String productName, int quantity,
                                    LocalDateTime expiresAt) {
    }
}
