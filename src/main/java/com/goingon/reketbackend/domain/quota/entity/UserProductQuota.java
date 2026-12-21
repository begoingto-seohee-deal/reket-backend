package com.goingon.reketbackend.domain.quota.entity;

import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor
public class UserProductQuota {
    private Long userId;
    private Long productId;

    private int confirmedQuantity;
    private int heldQuantity;
    private int waitingQuantity;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

