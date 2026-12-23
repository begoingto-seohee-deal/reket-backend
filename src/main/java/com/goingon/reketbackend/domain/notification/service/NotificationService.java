package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.domain.notification.dto.request.NotificationSearchRequest;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationReadAllResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationUnreadCountResponse;
import com.goingon.reketbackend.global.response.PageResponse;

import java.time.LocalDateTime;

public interface NotificationService {

    /**
     * 취소 재고 배정 알림을 저장한다. (NOTI-001, POL-ALC-007)
     * 호출한 배정 트랜잭션에 참여해 DB에 저장만 한다. 배정이 롤백되면 알림도 남지 않는다.
     * 외부 전송(SSE 등)은 하지 않는다. (transaction-policy: 락 보유 중 외부 호출 금지)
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

    record AllocationReservedNotice(Long userId, Long allocationId, String productName, int quantity,
                                    LocalDateTime expiresAt) {
    }
}
