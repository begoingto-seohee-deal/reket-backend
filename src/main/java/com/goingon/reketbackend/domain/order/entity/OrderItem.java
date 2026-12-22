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
    private Long allocationId; // 대기 배정 구매일 때만 (선착순은 null)
    private String productName;
    private int quantity;
    private long unitPrice;

    @Builder
    private OrderItem(Long orderId, Long productId, Long allocationId, String productName, int quantity,
                      long unitPrice) {
        this.orderId = orderId;
        this.productId = productId;
        this.allocationId = allocationId;
        this.productName = productName;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
    }
}
