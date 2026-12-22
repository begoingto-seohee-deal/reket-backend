package com.goingon.reketbackend.domain.waitlist.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Objects;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Waitlist {

    private Long waitlistId;
    private Long userId;
    private Long productId;
    private Long queueSequence;
    private Integer requestedQuantity;
    private Integer remainingQuantity;
    private WaitlistStatus status;
    private String idempotencyKey;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private Waitlist(Long userId, Long productId, Long queueSequence, int quantity, String idempotencyKey) {
        this.userId = userId;
        this.productId = productId;
        this.queueSequence = queueSequence;
        this.requestedQuantity = quantity;
        this.remainingQuantity = quantity;
        this.status = WaitlistStatus.ACTIVE;
        this.idempotencyKey = idempotencyKey;
    }

    /**
     * 신규 대기 신청. 미배정 수량은 신청 수량과 같다.
     */
    public static Waitlist create(Long userId, Long productId, long queueSequence, int quantity,
                                  String idempotencyKey) {
        return new Waitlist(userId, productId, queueSequence, quantity, idempotencyKey);
    }

    public boolean isOwnedBy(Long userId) {
        return Objects.equals(this.userId, userId);
    }

    public boolean isActive() {
        return status == WaitlistStatus.ACTIVE;
    }

    /**
     * 같은 멱등 키의 재요청이 처음 요청과 같은 내용인지 확인한다.
     */
    public boolean isSameRequest(Long productId, int quantity) {
        return Objects.equals(this.productId, productId) && this.requestedQuantity == quantity;
    }

    /**
     * 미배정 수량 감소. 기존 순번은 유지한다. (POL-WAIT-006)
     */
    public void decreaseRemaining(int newRemaining) {
        this.remainingQuantity = newRemaining;
    }

    /**
     * 대기 취소. 미배정 수량은 0이 된다. (POL-WAIT-009)
     */
    public void cancel() {
        this.status = WaitlistStatus.CANCELLED;
        this.remainingQuantity = 0;
    }
}
