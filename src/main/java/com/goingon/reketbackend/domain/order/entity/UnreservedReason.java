package com.goingon.reketbackend.domain.order.entity;

// 요청 수량을 다 확보하지 못한 이유
public enum UnreservedReason {
    SOLD_OUT,       // 판매 가능 재고 부족
    LIMIT_EXCEEDED  // 사용자별 잔여 구매 한도 부족
}
