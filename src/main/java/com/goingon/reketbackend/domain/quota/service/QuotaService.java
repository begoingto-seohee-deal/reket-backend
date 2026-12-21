package com.goingon.reketbackend.domain.quota.service;

public interface QuotaService {

    // 사용자별 추가 구매 가능 수량 조회
    int getRemainingQuantity(Long productId, Long userId);

    // 구매 한도 데이터 생성 또는 잠금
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
