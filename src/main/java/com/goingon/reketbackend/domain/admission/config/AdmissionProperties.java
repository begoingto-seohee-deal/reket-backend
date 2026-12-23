package com.goingon.reketbackend.domain.admission.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 접속 대기열 정책 값 (5.7, application.yml의 reket.admission). 시작값은 합의 5 제안값이고 k6 부하 테스트(5.7.8)로 조정한다.
 *
 * @param enabled        주문 생성 때 입장을 확인할지. 꺼져 있으면 확인 없이 주문한다 (대기열 API는 그대로 동작).
 *                       운영은 프론트 대기열 화면이 준비될 때까지 끄고(환경변수 ADMISSION_ENABLED), 테스트 공통 설정도 끈다
 * @param maxAdmitted    이벤트당 동시에 입장해 있을 수 있는 인원
 * @param admittedTtl    입장 유효 시간. 이 시간 안에 주문을 만들 수 있다. 주문의 10분 확정 기한과는 별개다
 * @param dropAfter      대기 중 이 시간 넘게 순번 조회가 없으면 떠난 것으로 보고 입장 차례에서 건너뛴다
 * @param admitScanLimit 입장 처리 한 번에 줄에서 꺼내 볼 최대 인원 (이탈자 포함). Lua 실행 시간이 길어지지 않게 막는다
 */
@ConfigurationProperties(prefix = "reket.admission")
public record AdmissionProperties(
        boolean enabled,
        int maxAdmitted,
        Duration admittedTtl,
        Duration dropAfter,
        int admitScanLimit
) {
}
