package com.goingon.reketbackend.domain.allocation.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 취소 재고 배정 한 건. 대기 신청(waitlist) 하나에 여러 건이 생길 수 있다. (부분 배정)
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StockAllocation {

    /** 배정 시점부터 구매 권한을 갖는 시간 (POL-ALC-006, 012) */
    public static final Duration HOLD_DURATION = Duration.ofHours(3);

    private Long allocationId;
    private Long waitlistId;
    private Integer quantity;
    private AllocationStatus status;
    private LocalDateTime allocatedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime resolvedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private StockAllocation(Long waitlistId, int quantity, LocalDateTime allocatedAt) {
        this.waitlistId = waitlistId;
        this.quantity = quantity;
        this.status = AllocationStatus.RESERVED;
        this.allocatedAt = allocatedAt;
        this.expiresAt = allocatedAt.plus(HOLD_DURATION);
    }

    /**
     * 새 배정. 배정 시점부터 독립적으로 3시간 확보한다.
     */
    public static StockAllocation reserve(Long waitlistId, int quantity, LocalDateTime allocatedAt) {
        return new StockAllocation(waitlistId, quantity, allocatedAt);
    }
}
