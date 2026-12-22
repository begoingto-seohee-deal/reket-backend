package com.goingon.reketbackend.domain.allocation.dto.response;

/**
 * @param orderId 확정으로 생성된 WAITLIST 주문 ID
 */
public record AllocationConfirmResponse(
        AllocationResponse allocation,
        Long orderId
) {
}
