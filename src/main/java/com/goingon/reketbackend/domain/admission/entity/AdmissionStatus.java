package com.goingon.reketbackend.domain.admission.entity;

/**
 * 접속 대기열에서 사용자의 상태.
 */
public enum AdmissionStatus {
    /** 줄에서 차례를 기다리는 중 */
    WAITING,
    /** 입장함. 입장 만료 시각(admittedUntil)까지 주문할 수 있다 */
    ADMITTED
}
