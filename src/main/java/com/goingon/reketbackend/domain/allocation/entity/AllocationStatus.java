package com.goingon.reketbackend.domain.allocation.entity;

/**
 * stock_allocations.status (01-schema.sql ck_allocations_status와 같다).
 */
public enum AllocationStatus {
    RESERVED,   // 3시간 확보 중
    CONFIRMED,  // 배정 상품 구매 확정
    REJECTED,   // 사용자 거절
    EXPIRED,    // 확정 기한 만료
    CANCELLED   // 관련 배정 취소 (POL-ALC-016. POL-ALC-009로 발생하지 않음)
}
