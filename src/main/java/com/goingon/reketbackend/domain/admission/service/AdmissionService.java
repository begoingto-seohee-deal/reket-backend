package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;

/**
 * 판매 이벤트 접속 대기열 (5.7). 구매 화면에 들어올 수 있는 사람 수를 제한해 주문 API로 가는 요청을 줄인다.
 * 상품 대기 신청(waitlist)과는 다른 기능이다.
 */
public interface AdmissionService {

    /**
     * 줄에 선다. 판매 기간(시작 시각 정각 ~ 종료 시각 직전)에만 가능하다.
     * 이미 줄에 있으면 처음 순번을, 이미 입장해 있으면 입장 상태를 그대로 돌려준다(멱등).
     */
    AdmissionResponse enter(Long eventId, Long userId);

    /**
     * 내 상태와 순번. 대기 중이면 마지막 확인 시각을 갱신한다(이탈 판단용).
     */
    AdmissionResponse getMyStatus(Long eventId, Long userId);

    /**
     * 줄에서 나가거나 입장을 반납한다. 줄에 없어도 성공한다(멱등).
     */
    void leave(Long eventId, Long userId);

    /**
     * 주문 생성 전에 입장을 확인한다 (5.7.5). 입장하지 않았거나 입장 만료 시각이 지났으면 403 ADMISSION_REQUIRED.
     * 설정(reket.admission.enabled)이 꺼져 있으면 확인하지 않는다.
     * Redis를 읽지 못하면 저장소 예외가 그대로 나가 503 SERVICE_UNAVAILABLE이 된다(fail-closed, 12/23 합의).
     */
    void validateAdmission(Long eventId, Long userId);

    /**
     * 판매 중인 모든 이벤트에서 빈자리만큼 대기자를 입장시킨다 (입장 스케줄러, 5.7.4).
     * 만료된 입장은 정리하고(5.7.6), 오래 확인이 없던 대기자는 건너뛰고 줄에서 뺀다(5.7.7).
     */
    void admitOngoingEvents();
}
