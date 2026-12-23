package com.goingon.reketbackend.domain.admission.scheduler;

import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 접속 대기열 입장 스케줄러 (5.7.4). 판매 중인 이벤트마다 빈자리만큼 대기자를 입장시킨다.
 * <p>
 * - 입장 처리는 Redis Lua 하나라서 서버가 여러 대여도, 실행이 겹쳐도 최대 인원을 넘기지 않는다.
 * - 이벤트 목록도 Redis에 있어 DB를 조회하지 않는다. Redis 장애로 실패하면 다음 주기에 다시 한다.
 * - 입장 만료 시각이 지난 자리 회수(5.7.6)와 이탈자 정리(5.7.7)도 같은 실행에서 한다.
 */
@Component
@RequiredArgsConstructor
public class AdmissionScheduler {

    private final AdmissionService admissionService;

    @Scheduled(fixedDelayString = "${reket.admission.admit-delay:PT1S}",
            initialDelayString = "${reket.admission.admit-delay:PT1S}")
    public void admit() {
        admissionService.admitOngoingEvents();
    }
}
