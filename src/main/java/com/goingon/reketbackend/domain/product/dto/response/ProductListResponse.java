package com.goingon.reketbackend.domain.product.dto.response;

public record ProductListResponse(
    Long productId,
    Long eventId,
    String name,
    String imageUrl,
    Long price,
    Integer purchaseLimit,
    Integer availableStock
) {
}
