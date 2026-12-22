package com.goingon.reketbackend.domain.order.dto.response;

import com.goingon.reketbackend.domain.order.entity.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;

// 하나도 확보하지 못하면 주문을 만들지 않아 orderId·status·시각은 null이다.
public record CreateOrderResponse(
    Long orderId,
    OrderStatus status,
    LocalDateTime reservedAt,
    LocalDateTime expiresAt,
    long totalPrice,
    List<ReservedItemResponse> items
) {
}
