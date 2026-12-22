package com.goingon.reketbackend.domain.order.entity;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderItem {
    private Long orderItemId;
    private Long orderId;
    private Long productId;
    private String productName;
    private int quantity;
    private long unitPrice;

    @Builder
    private OrderItem(Long orderId, Long productId, String productName, int quantity, long unitPrice) {
        this.orderId = orderId;
        this.productId = productId;
        this.productName = productName;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
    }
}
