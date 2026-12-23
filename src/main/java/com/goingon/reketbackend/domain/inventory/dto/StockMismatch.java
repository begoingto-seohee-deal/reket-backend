package com.goingon.reketbackend.domain.inventory.dto;

/** 재고 대사 결과: 저장된 수량(stored)과 주문·배정에서 계산한 수량(actual)이 다른 상품. */
public record StockMismatch(
    Long productId,
    int storedHold,
    int actualHold,
    int storedConfirmed,
    int actualConfirmed
) {
}
