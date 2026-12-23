package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.config.LoginProperties;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.CommonErrorCode;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 로그인 비밀번호 비교를 정해진 수만큼만 동시에 실행한다. (#117)
 *
 * <p>전에는 로그인 트랜잭션이 커넥션 풀(10개)을 붙잡아 우연히 동시 실행 수가 제한됐다. 트랜잭션을 뺀 뒤에는
 * 몰린 로그인이 BCrypt를 한꺼번에 돌려 CPU를 다 쓰고, 대기열·주문 요청과 Redis 응답 처리까지 밀렸다.
 * 그 제한을 의도적으로 여기 둔다. 차례를 못 받으면 오래 붙잡지 않고 503으로 돌려보낸다.
 *
 * <p>로그인에만 쓴다. 회원가입·탈퇴는 몰리는 기능이 아니라 제한하지 않는다.
 */
@Component
public class LoginPasswordChecker {

    private final PasswordEncoder passwordEncoder;
    private final Semaphore permits;
    private final long acquireTimeoutMillis;

    public LoginPasswordChecker(PasswordEncoder passwordEncoder, LoginProperties properties) {
        if (properties.maxConcurrent() < 1) {
            throw new IllegalArgumentException("reket.auth.login.max-concurrent는 1 이상이어야 합니다.");
        }
        this.passwordEncoder = passwordEncoder;
        // 공정 모드: 먼저 기다린 요청이 먼저 비교한다. 늦게 온 요청이 앞질러 먼저 온 요청만 타임아웃되는 것을 막는다.
        this.permits = new Semaphore(properties.maxConcurrent(), true);
        this.acquireTimeoutMillis = properties.acquireTimeout().toMillis();
    }

    public boolean matches(String rawPassword, String encodedPassword) {
        acquire();
        try {
            return passwordEncoder.matches(rawPassword, encodedPassword);
        } finally {
            permits.release();
        }
    }

    private void acquire() {
        try {
            if (!permits.tryAcquire(acquireTimeoutMillis, TimeUnit.MILLISECONDS)) {
                throw new BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
    }
}
