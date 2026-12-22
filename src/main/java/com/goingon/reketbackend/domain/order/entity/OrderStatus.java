package com.goingon.reketbackend.domain.order.entity;

public enum OrderStatus {
    RESERVED,   // 재고 임시 확보 (expiresAt까지 확정 가능)
    CONFIRMED,  // 구매 확정
    CANCELLED,  // 주문 취소
    EXPIRED     // 구매 확정 시간 만료
}
