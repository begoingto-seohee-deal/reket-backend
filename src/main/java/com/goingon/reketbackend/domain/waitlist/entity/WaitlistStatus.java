package com.goingon.reketbackend.domain.waitlist.entity;

/**
 * waitlists.status (01-schema.sql ck_waitlists_status와 같다).
 */
public enum WaitlistStatus {
    ACTIVE,     // 미배정 수량이 남아 있거나 배정 처리 중
    COMPLETED,  // 신청 수량 구매 처리 완료
    CANCELLED,  // 사용자 취소, 배정 거절·만료로 종료
    CLOSED      // 재배정 마감으로 종료
}
