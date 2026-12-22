package com.goingon.reketbackend.domain.product.entity;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Product {

    private Long productId;
    private Long eventId;

    private String name;
    private String description;
    private String imageUrl;

    private Long price;
    private Integer purchaseLimit;

    private Boolean isDeleted;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Builder
    private Product(
        Long eventId,
        String name,
        String description,
        String imageUrl,
        Long price,
        Integer purchaseLimit
    ) {
        this.eventId = eventId;
        this.name = name;
        this.description = description;
        this.imageUrl = imageUrl;
        this.price = price;
        this.purchaseLimit = purchaseLimit;
    }
}
