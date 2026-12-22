package com.goingon.reketbackend.domain.quota.service;

import com.goingon.reketbackend.domain.quota.dto.response.ProductQuotaResponse;

import java.util.List;

public interface QuotaService {

    // 사용자별 추가 구매 가능 수량 조회
    int getRemainingQuantity(Long productId, Long userId);

    // 이벤트의 삭제되지 않은 상품별 내 한도 사용 현황 조회 (상품 ID 오름차순)
    List<ProductQuotaResponse> getMyQuotas(Long eventId, Long userId);

    /**
     * 사용자별 상품 구매 한도 데이터 생성 및 배타적 잠금 획득.
     *
     * INSERT ... ON DUPLICATE KEY UPDATE를 사용하므로
     * 잠금 순서 일관성 유지 및 데드락 위험 감소를 위해
     * 반드시 inventoryService.lockByProductId(productId)
     * 호출 이후 동일 트랜잭션에서 실행한다.
     */
    void lockOrCreate(Long productId, Long userId);
    // 대기 신청 수량 증가
    void addWaiting(Long productId, Long userId, int quantity);

    // 대기 취소 수량 차감
    void releaseWaiting(Long productId, Long userId, int quantity);

    // 대기 수량 → 임시 확보 수량
    void moveWaitingToHeld(Long productId, Long userId, int quantity);

    // 임시 확보 수량 해제
    void releaseHeld(Long productId, Long userId, int quantity);
}
