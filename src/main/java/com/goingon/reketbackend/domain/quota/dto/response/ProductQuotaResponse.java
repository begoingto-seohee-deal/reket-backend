package com.goingon.reketbackend.domain.quota.dto.response;

// 상품별 내 구매 한도 사용 현황과 추가로 구매·대기 신청할 수 있는 수량
public record ProductQuotaResponse(
    Long productId,
    int purchaseLimit,
    int confirmedQuantity,
    int heldQuantity,
    int waitingQuantity,
    int remainingQuantity
) {
}
