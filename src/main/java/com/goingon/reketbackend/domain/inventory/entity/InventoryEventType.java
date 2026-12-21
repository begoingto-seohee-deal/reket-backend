package com.goingon.reketbackend.domain.inventory.entity;

public enum InventoryEventType {
    //초기 재고 등록
    STOCK_INITIALIZED,

    //선착순 주문 임시 확보
    ORDER_RESERVED,

    // 주문 구매 확정
    ORDER_CONFIRMED,

    // 주문 취소
    ORDER_CANCELLED,

    // 주문 임시 확보 만료
    ORDER_EXPIRED,

    // 대기자 재고 배정
    ALLOCATION_RESERVED,

    // 배정 구매 확정
    ALLOCATION_CONFIRMED,

    // 배정 거절
    ALLOCATION_REJECTED,

    // 배정 만료
    ALLOCATION_EXPIRED,

    // 보류 재고 판매 가능 전환
    PENDING_RELEASED,

    // 판매 시작 전 초기 재고 증가
    INITIAL_STOCK_INCREASED,

    // 판매 시작 전 초기 재고 감소
    INITIAL_STOCK_DECREASED
}
