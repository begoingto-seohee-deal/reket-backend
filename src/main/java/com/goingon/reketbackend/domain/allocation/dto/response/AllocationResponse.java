package com.goingon.reketbackend.domain.allocation.dto.response;

import com.goingon.reketbackend.domain.allocation.entity.AllocationDetail;
import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;

import java.time.LocalDateTime;

/**
 * @param expiresAt  이 시각 전까지 구매 확정할 수 있다(정각부터 만료). 남은 시간은 서버 시각 API로 보정해 표시한다.
 * @param resolvedAt 확정·거절·만료된 시각. RESERVED이면 null
 */
public record AllocationResponse(
        Long allocationId,
        Long waitlistId,
        Long productId,
        Integer quantity,
        AllocationStatus status,
        LocalDateTime allocatedAt,
        LocalDateTime expiresAt,
        LocalDateTime resolvedAt
) {

    public static AllocationResponse from(AllocationDetail allocation) {
        return new AllocationResponse(
                allocation.getAllocationId(),
                allocation.getWaitlistId(),
                allocation.getProductId(),
                allocation.getQuantity(),
                allocation.getStatus(),
                allocation.getAllocatedAt(),
                allocation.getExpiresAt(),
                allocation.getResolvedAt()
        );
    }
}
