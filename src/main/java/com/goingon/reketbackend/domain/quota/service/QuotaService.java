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
    /**
     * 한도 행을 생성·배타 잠금하고 잠금 읽기로 최신 잔여 수량을 반환한다(0 미만이면 0).
     * 같은 트랜잭션의 일반 SELECT는 첫 스냅샷을 보므로, 주문처럼 앞서 다른 조회를 한 경우 이 메서드로 읽는다.
     * inventoryService 재고 잠금 이후 같은 트랜잭션에서 호출한다.
     */
    int lockAndGetRemaining(Long productId, Long userId);

    // 구매 한도 검증 및 임시 확보 수량 증가 (선착순 주문)
    void addHeld(Long productId, Long userId, int quantity);

    // 임시 확보 수량 → 구매 확정 수량
    void moveHeldToConfirmed(Long productId, Long userId, int quantity);

    // 확정 주문 취소 시 구매 확정 수량 차감
    void releaseConfirmed(Long productId, Long userId, int quantity);

    // 대기 신청 수량 증가
    void addWaiting(Long productId, Long userId, int quantity);

    // 대기 취소 수량 차감
    void releaseWaiting(Long productId, Long userId, int quantity);

    // 대기 수량 → 임시 확보 수량
    void moveWaitingToHeld(Long productId, Long userId, int quantity);

    // 임시 확보 수량 해제
    void releaseHeld(Long productId, Long userId, int quantity);
}
