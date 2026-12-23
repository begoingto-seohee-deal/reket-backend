package com.goingon.reketbackend.domain.inventory.dto;

/** 구매 한도 대사 결과: 저장된 수량(stored)과 주문·배정·대기에서 계산한 수량(actual)이 다른 사용자·상품. */
public record QuotaMismatch(
    Long productId,
    Long userId,
    int storedHeld,
    int actualHeld,
    int storedConfirmed,
    int actualConfirmed,
    int storedWaiting,
    int actualWaiting
) {
}
