package com.goingon.reketbackend.domain.inventory.service;

import java.util.List;
import java.util.Optional;

public interface InventoryService {

    //상품별 재고 조회 및 비관적 잠금
    StockSnapshot lockByProductId(Long productId);

    // 상품별 재고 조회 및 배타적 잠금 (재고 미존재 허용)
    Optional<StockSnapshot> findAndLockByProductId(Long productId);

    //상품별 대기 순번 발급
    long issueWaitlistSequence(Long productId);

    //배정 보류 재고 -> 임시 확보 재고
    void holdPendingStock(
        Long productId,
        Long allocationId,
        int quantity
    );

    // 배정 거절 또는 만료 시 임시 확보 → 배정 보류
    void returnAllocationToPending(
        Long productId,
        Long allocationId,
        int quantity,
        ReleaseReason reason
    );

    void releasePendingStock(Long productId, int quantity, String movementKey);

    // 스케줄러에서 재배정이 필요한 상품 조회
    List<Long> findPendingProductIds(
        long afterProductId,
        int limit
    );

    // 상품 등록 시 초기 재고 생성
    void initializeStock(Long productId, int initialStock);

    /**
     * 판매 시작 전 초기 재고 수정
     * 호출하는 상위 서비스에서 판매 시작 여부를 검증해야 한다.
     */
    void updateInitialStock(Long productId, int initialStock);

    // 상품별 구매 가능 재고 조회
    int getAvailableStock(Long productId);

    enum ReleaseReason{
        REJECTED,
        EXPIRED
    }

    //재고 잠금 시 반환할 현재 재고 정보
    record StockSnapshot(
        int availableStock, //가능한재고
        int pendingStock  // 미배정 재고
    ){}

}
