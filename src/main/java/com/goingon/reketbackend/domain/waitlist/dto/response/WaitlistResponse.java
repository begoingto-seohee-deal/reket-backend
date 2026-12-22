package com.goingon.reketbackend.domain.waitlist.dto.response;

import com.goingon.reketbackend.domain.waitlist.entity.Waitlist;
import com.goingon.reketbackend.domain.waitlist.entity.WaitlistStatus;

import java.time.LocalDateTime;

/**
 * @param currentRank 같은 상품에서 현재 몇 번째로 기다리는지(1부터). 목록·상세 조회 모두 같은 규칙으로 채우며,
 *                    진행 중이 아니거나 미배정 수량이 없으면 null.
 */
public record WaitlistResponse(
        Long waitlistId,
        Long productId,
        Long queueSequence,
        Integer requestedQuantity,
        Integer remainingQuantity,
        WaitlistStatus status,
        Long currentRank,
        LocalDateTime createdAt
) {

    public static WaitlistResponse from(Waitlist waitlist) {
        return of(waitlist, null);
    }

    public static WaitlistResponse of(Waitlist waitlist, Long currentRank) {
        return new WaitlistResponse(
                waitlist.getWaitlistId(),
                waitlist.getProductId(),
                waitlist.getQueueSequence(),
                waitlist.getRequestedQuantity(),
                waitlist.getRemainingQuantity(),
                waitlist.getStatus(),
                currentRank,
                waitlist.getCreatedAt()
        );
    }
}
