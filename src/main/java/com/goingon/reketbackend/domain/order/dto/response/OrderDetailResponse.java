package com.goingon.reketbackend.domain.order.dto.response;

import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;

import java.time.LocalDateTime;
import java.util.List;

public record OrderDetailResponse(
    Long orderId,
    Long eventId,
    String eventTitle,
    OrderType orderType,
    OrderStatus status,
    long totalPrice,
    LocalDateTime reservedAt,
    LocalDateTime expiresAt,
    LocalDateTime confirmedAt,
    LocalDateTime cancelledAt,
    LocalDateTime cancelDeadlineAt,
    List<OrderItemResponse> items
) {
}
