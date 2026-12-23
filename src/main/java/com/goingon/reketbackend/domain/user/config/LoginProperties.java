package com.goingon.reketbackend.domain.user.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 로그인 비밀번호 비교 동시 실행 제한 (application.yml의 reket.auth.login, #117).
 *
 * <p>BCrypt 비교는 CPU를 많이 쓴다. 오픈 순간 로그인이 몰려 한꺼번에 돌면 CPU를 다 써서 대기열·주문까지 느려진다.
 * 동시에 비교하는 수를 제한해 다른 기능이 쓸 CPU를 남긴다. 값은 k6 부하 테스트로 정한다.
 *
 * @param maxConcurrent  동시에 비밀번호를 비교할 수 있는 요청 수
 * @param acquireTimeout 차례를 기다리는 최대 시간. 넘으면 503 SERVICE_UNAVAILABLE
 */
@ConfigurationProperties(prefix = "reket.auth.login")
public record LoginProperties(
        int maxConcurrent,
        Duration acquireTimeout
) {
}
