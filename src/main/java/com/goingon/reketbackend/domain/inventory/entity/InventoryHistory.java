package com.goingon.reketbackend.domain.inventory.entity;

import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class InventoryHistory {

    //재고 이동 이력ID
    private Long historyId;

    // 주문 관련 이동에 사용
    private Long orderId;

    // 상품 ID
    private Long productId;

    // 대기 배정 관련 이동에 사용
    private Long allocationId;

    // 이동 전 재고 상태
    private InventoryState fromState;

    // 이동 후 재고 상태
    private InventoryState toState;

    // 이동 수량
    private int quantity;

    // 이동 원인
    private InventoryEventType eventType;

    // 중복 재고 이동 방지용 멱등 키
    private String movementKey;

    private LocalDateTime createdAt;

}
