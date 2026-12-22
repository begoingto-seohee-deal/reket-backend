package com.goingon.reketbackend.domain.product.dto.response;

public record ProductDetailResponse(
    Long productId,
    Long eventId,
    String name,
    String description,
    String imageUrl,
    Long price,
    Integer purchaseLimit,
    Integer availableStock
) {
}
