package com.goingon.reketbackend.domain.order.dto.response;

import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;

import java.time.LocalDateTime;

public record OrderSummaryResponse(
    Long orderId,
    Long eventId,
    String eventTitle,
    OrderType orderType,
    OrderStatus status,
    long totalPrice,
    int itemCount,
    LocalDateTime reservedAt,
    LocalDateTime expiresAt,
    LocalDateTime confirmedAt,
    LocalDateTime cancelledAt
) {
}
