package com.goingon.reketbackend.domain.order.dto.response;

import com.goingon.reketbackend.domain.order.entity.UnreservedReason;

// 상품별 요청·확보·미확보 수량 (POL-ORD-005)
public record ReservedItemResponse(
    Long productId,
    String productName,
    long unitPrice,
    int requestedQuantity,
    int reservedQuantity,
    int unreservedQuantity,
    UnreservedReason unreservedReason
) {
}
