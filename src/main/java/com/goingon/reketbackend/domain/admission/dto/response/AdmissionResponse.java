package com.goingon.reketbackend.domain.admission.dto.response;

import com.goingon.reketbackend.domain.admission.entity.AdmissionStatus;

import java.time.LocalDateTime;

/**
 * 내 접속 대기열 상태.
 *
 * @param status        WAITING(대기 중) 또는 ADMITTED(입장)
 * @param rank          내 순번. 내 앞 사람 수 + 1 (1이면 다음 차례). ADMITTED면 null
 * @param waitingCount  지금 줄에 서 있는 전체 인원. ADMITTED면 null
 * @param admittedUntil 입장 만료 시각. 이 시각 전까지 주문할 수 있다. WAITING이면 null
 */
public record AdmissionResponse(
        AdmissionStatus status,
        Long rank,
        Long waitingCount,
        LocalDateTime admittedUntil
) {

    public static AdmissionResponse waiting(long rank, long waitingCount) {
        return new AdmissionResponse(AdmissionStatus.WAITING, rank, waitingCount, null);
    }

    public static AdmissionResponse admitted(LocalDateTime admittedUntil) {
        return new AdmissionResponse(AdmissionStatus.ADMITTED, null, null, admittedUntil);
    }
}
