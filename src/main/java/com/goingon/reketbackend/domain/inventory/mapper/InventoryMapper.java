package com.goingon.reketbackend.domain.inventory.mapper;

import com.goingon.reketbackend.domain.inventory.entity.Inventory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

@Mapper
public interface InventoryMapper {
    //상품 등록 시 초기 재고 생성
    int insert(
        @Param("productId") Long productId,
        @Param("initialStock") int initialStock
    );

    // 판매 시작 전 초기 재고 수정
    int updateInitialStock(
        @Param("productId") Long productId,
        @Param("initialStock") int initialStock
    );

    //일반 재고 조회
    Optional<Inventory> findByProductId(
        @Param("productId") Long productId
    );

    //재고 조회 및 비관적 잠금
    Optional<Inventory> findByProductIdForUpdate(
        @Param("productId") Long productId
    );

    //다음 대기 순번 증가
    int incrementWaitlistSequence(
        @Param("productId") Long productId
    );

    // 배정 보류 재고 → 임시 확보 재고
    int movePendingToHold(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    // 임시 확보 재고 → 배정 보류 재고
    int moveHoldToPending(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    // 배정 보류 재고 → 판매 가능 재고
    // 판매 가능 → 임시 확보 (선착순 주문)
    int moveAvailableToHold(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    // 임시 확보 → 구매 확정
    int moveHoldToConfirmed(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    // 구매 확정 → 배정 보류 (확정 주문 취소)
    int moveConfirmedToPending(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    int movePendingToAvailable(
        @Param("productId") Long productId,
        @Param("quantity") int quantity
    );

    // 배정 보류 재고가 존재하는 상품 조회
    List<Long> findPendingProductIds(
        @Param("afterProductId") long afterProductId,
        @Param("limit") int limit
    );

}
