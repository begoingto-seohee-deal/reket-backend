package com.goingon.reketbackend.domain.allocation.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 배정 + 소유자·상품 (stock_allocations JOIN waitlists). 소유자와 상품은 대기 신청에서 온다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationDetail {

    private Long allocationId;
    private Long waitlistId;
    private Long userId;
    private Long productId;
    private Integer quantity;
    private AllocationStatus status;
    private LocalDateTime allocatedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime resolvedAt;

    public boolean isOwnedBy(Long userId) {
        return Objects.equals(this.userId, userId);
    }

    public boolean isReserved() {
        return status == AllocationStatus.RESERVED;
    }

    /**
     * 만료 시각 정각부터 만료로 본다. `now < expires_at`일 때만 확정할 수 있다. (회의록 7번)
     */
    public boolean isExpiredAt(LocalDateTime now) {
        return !now.isBefore(expiresAt);
    }
}
