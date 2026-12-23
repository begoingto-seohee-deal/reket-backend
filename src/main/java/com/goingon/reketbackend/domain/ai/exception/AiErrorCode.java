package com.goingon.reketbackend.domain.ai.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AiErrorCode implements ErrorCode {

    AI_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "지금은 AI 기능을 사용할 수 없습니다. 직접 작성해 주세요."),
    AI_DAILY_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "오늘 사용할 수 있는 AI 생성 횟수를 모두 썼습니다. 내일 다시 이용해 주세요."),
    AI_GENERATION_FAILED(HttpStatus.BAD_GATEWAY, "AI가 응답하지 못했습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus httpStatus;
    private final String message;

    AiErrorCode(HttpStatus httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
    }

    @Override
    public String getCode() {
        return name();
    }

    @Override
    public String getMessage() {
        return message;
    }

    @Override
    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}
