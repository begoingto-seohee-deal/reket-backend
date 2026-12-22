package com.goingon.reketbackend.domain.order.entity;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order {
    private Long orderId;
    private Long userId;
    private Long eventId;
    private OrderType orderType;
    private OrderStatus status;
    private long totalPrice;
    private LocalDateTime reservedAt;
    private LocalDateTime expiresAt;
    private LocalDateTime confirmedAt;
    private LocalDateTime cancelledAt;
    private String idempotencyKey;

    // 조회 시 sale_events에서 함께 읽는 값
    private String eventTitle;
    private LocalDateTime cancelDeadlineAt;

    @Builder
    private Order(Long userId, Long eventId, OrderType orderType, long totalPrice,
                  LocalDateTime reservedAt, LocalDateTime expiresAt, String idempotencyKey) {
        this.userId = userId;
        this.eventId = eventId;
        this.orderType = orderType;
        this.status = OrderStatus.RESERVED;
        this.totalPrice = totalPrice;
        this.reservedAt = reservedAt;
        this.expiresAt = expiresAt;
        this.idempotencyKey = idempotencyKey;
    }

    public boolean isOwnedBy(Long userId) {
        return this.userId.equals(userId);
    }

    // 확보 만료 시각 정각부터 만료로 본다.
    public boolean isExpiredAt(LocalDateTime now) {
        return !now.isBefore(expiresAt);
    }

    // 만료 스케줄러가 처리하기 전이라도 만료 시각이 지난 RESERVED는 EXPIRED로 보여 준다.
    public OrderStatus displayStatus(LocalDateTime now) {
        return status == OrderStatus.RESERVED && isExpiredAt(now) ? OrderStatus.EXPIRED : status;
    }
}
