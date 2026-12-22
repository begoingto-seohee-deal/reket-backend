package com.goingon.reketbackend.domain.order.dto.response;

public record OrderItemResponse(
    Long orderItemId,
    Long productId,
    String productName,
    long unitPrice,
    int quantity
) {
}
