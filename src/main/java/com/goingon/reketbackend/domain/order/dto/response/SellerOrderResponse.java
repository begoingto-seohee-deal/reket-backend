package com.goingon.reketbackend.domain.order.dto.response;

import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 판매자용 이벤트 주문. 구매자를 알 수 있는 값(회원 ID, 이름, 연락처)은 담지 않는다.
 */
public record SellerOrderResponse(
    Long orderId,
    OrderType orderType,
    OrderStatus status,
    long totalPrice,
    LocalDateTime reservedAt,
    LocalDateTime expiresAt,
    LocalDateTime confirmedAt,
    LocalDateTime cancelledAt,
    List<OrderItemResponse> items
) {
}
