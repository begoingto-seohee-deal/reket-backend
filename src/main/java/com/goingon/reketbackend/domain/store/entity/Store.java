package com.goingon.reketbackend.domain.store.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Objects;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Store {

    private Long storeId;
    private Long userId;
    private Integer categoryId;
    private String name;
    private String description;
    private String imageUrl;
    private String phoneNumber;
    private String email;
    private String businessRegistrationNumber;
    private boolean isDeleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    private Store(Long userId, Integer categoryId, String name, String description, String imageUrl,
                  String phoneNumber, String email, String businessRegistrationNumber) {
        this.userId = userId;
        this.categoryId = categoryId;
        this.name = name;
        this.description = description;
        this.imageUrl = imageUrl;
        this.phoneNumber = phoneNumber;
        this.email = email;
        this.businessRegistrationNumber = businessRegistrationNumber;
    }

    /**
     * 신규 상점 생성. storeId, createdAt, updatedAt은 DB가 채운다.
     */
    public static Store create(Long userId, Integer categoryId, String name, String description, String imageUrl,
                               String phoneNumber, String email, String businessRegistrationNumber) {
        return new Store(userId, categoryId, name, description, imageUrl, phoneNumber, email,
                businessRegistrationNumber);
    }

    /**
     * 상점 정보 수정. 소유자(userId)는 바꾸지 않는다.
     */
    public void update(Integer categoryId, String name, String description, String imageUrl,
                       String phoneNumber, String email, String businessRegistrationNumber) {
        this.categoryId = categoryId;
        this.name = name;
        this.description = description;
        this.imageUrl = imageUrl;
        this.phoneNumber = phoneNumber;
        this.email = email;
        this.businessRegistrationNumber = businessRegistrationNumber;
    }

    public boolean isOwnedBy(Long userId) {
        return Objects.equals(this.userId, userId);
    }
}
