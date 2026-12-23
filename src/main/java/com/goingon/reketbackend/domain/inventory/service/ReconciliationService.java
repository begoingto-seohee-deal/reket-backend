package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.dto.QuotaMismatch;
import com.goingon.reketbackend.domain.inventory.dto.StockMismatch;

import java.util.List;

/**
 * 재고·구매 한도 대사: 저장된 수량을 실제 주문·배정·대기와 비교해 어긋난 것을 찾는다. (#121)
 * 찾기만 하고 고치지 않는다. 원인을 모른 채 덮어쓰면 잘못된 값이 정상처럼 남을 수 있다.
 */
public interface ReconciliationService {

    // 대사할 상품 ID 조회 (afterProductId 다음부터 오름차순)
    List<Long> findProductIds(long afterProductId, int limit);

    // 재고가 주문·배정과 다른 상품
    List<StockMismatch> findStockMismatches(List<Long> productIds);

    // 한도 사용량이 주문·배정·대기와 다른 사용자·상품
    List<QuotaMismatch> findQuotaMismatches(List<Long> productIds);
}
