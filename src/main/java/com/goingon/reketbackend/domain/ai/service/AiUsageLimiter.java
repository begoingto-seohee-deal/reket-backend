package com.goingon.reketbackend.domain.ai.service;

import com.goingon.reketbackend.domain.ai.config.AiProperties;
import com.goingon.reketbackend.domain.ai.exception.AiErrorCode;
import com.goingon.reketbackend.domain.ai.store.AiUsageStore;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;

/**
 * 모든 AI 기능이 하루 횟수를 함께 쓴다. 권한 확인을 마친 뒤, AI를 부르기 직전에 호출한다.
 */
@Component
@RequiredArgsConstructor
public class AiUsageLimiter {

    private final AiUsageStore aiUsageStore;
    private final AiProperties properties;
    private final Clock clock;

    /** 실패한 호출도 비용이 들 수 있어, 결과와 관계없이 호출 전에 센다. */
    public void use(Long userId) {
        if (!properties.isConfigured()) {
            throw new BusinessException(AiErrorCode.AI_NOT_CONFIGURED);
        }
        if (aiUsageStore.increase(LocalDate.now(clock), userId) > properties.dailyLimit()) {
            throw new BusinessException(AiErrorCode.AI_DAILY_LIMIT_EXCEEDED);
        }
    }
}
