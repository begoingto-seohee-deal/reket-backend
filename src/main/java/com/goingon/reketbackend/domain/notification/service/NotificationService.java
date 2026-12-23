package com.goingon.reketbackend.domain.notification.service;

import java.time.LocalDateTime;

public interface NotificationService {

    /**
     * 취소 재고 배정 알림을 저장한다. (NOTI-001, POL-ALC-007)
     * 호출한 배정 트랜잭션에 참여해 DB에 저장만 한다. 배정이 롤백되면 알림도 남지 않는다.
     * 외부 전송(SSE 등)은 하지 않는다. (transaction-policy: 락 보유 중 외부 호출 금지)
     */
    void createAllocationReserved(AllocationReservedNotice notice);

    record AllocationReservedNotice(Long userId, Long allocationId, String productName, int quantity,
                                    LocalDateTime expiresAt) {
    }
}
