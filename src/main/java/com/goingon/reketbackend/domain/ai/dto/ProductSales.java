package com.goingon.reketbackend.domain.ai.dto;

/**
 * 판매 분석에 쓰는 상품별 집계. 구매자를 알 수 있는 정보는 담지 않는다.
 */
public record ProductSales(
        String name,
        long price,
        int totalStock,
        int availableStock,
        int holdStock,
        int confirmedStock,
        int pendingStock,
        long confirmedAmount,
        int cancelledQuantity,
        int expiredQuantity,
        int waitingCount,
        int waitingQuantity
) {
}
