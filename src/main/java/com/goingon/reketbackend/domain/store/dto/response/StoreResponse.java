package com.goingon.reketbackend.domain.store.dto.response;

import com.goingon.reketbackend.domain.store.entity.Store;

import java.time.LocalDateTime;

public record StoreResponse(
        Long storeId,
        Integer categoryId,
        String name,
        String description,
        String imageUrl,
        String phoneNumber,
        String email,
        String businessRegistrationNumber,
        LocalDateTime createdAt
) {

    public static StoreResponse from(Store store) {
        return new StoreResponse(
                store.getStoreId(),
                store.getCategoryId(),
                store.getName(),
                store.getDescription(),
                store.getImageUrl(),
                store.getPhoneNumber(),
                store.getEmail(),
                store.getBusinessRegistrationNumber(),
                store.getCreatedAt()
        );
    }
}
