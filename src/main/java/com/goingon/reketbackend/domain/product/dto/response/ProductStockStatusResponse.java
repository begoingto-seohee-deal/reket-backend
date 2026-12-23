package com.goingon.reketbackend.domain.product.dto.response;

/**
 * 판매자용 상품별 재고 현황. 항상 total = available + hold + confirmed + pending 이다.
 *
 * @param totalStock     총 재고
 * @param availableStock 판매 가능
 * @param holdStock      임시 확보 (구매 확정 전 주문 + 확정 전 대기 배정)
 * @param confirmedStock 판매 확정
 * @param pendingStock   배정 보류 (취소 등으로 돌아와 대기자에게 갈 재고)
 */
public record ProductStockStatusResponse(
    Long productId,
    String name,
    Integer totalStock,
    Integer availableStock,
    Integer holdStock,
    Integer confirmedStock,
    Integer pendingStock
) {
}
