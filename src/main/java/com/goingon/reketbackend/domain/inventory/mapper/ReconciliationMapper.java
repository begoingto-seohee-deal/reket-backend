package com.goingon.reketbackend.domain.inventory.mapper;

import com.goingon.reketbackend.domain.inventory.dto.QuotaMismatch;
import com.goingon.reketbackend.domain.inventory.dto.StockMismatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 재고·한도 대사 전용 조회. 다른 도메인의 테이블도 읽지만 바꾸지는 않는다. (#121) */
@Mapper
public interface ReconciliationMapper {

    // 대사할 상품 ID를 순서대로 조회
    List<Long> findProductIds(
        @Param("afterProductId") long afterProductId,
        @Param("limit") int limit
    );

    // 임시 확보·구매 확정 재고가 주문·배정과 다른 상품
    List<StockMismatch> findStockMismatches(
        @Param("productIds") List<Long> productIds
    );

    // 한도 사용량이 주문·배정·대기와 다른 사용자·상품
    List<QuotaMismatch> findQuotaMismatches(
        @Param("productIds") List<Long> productIds
    );
}
