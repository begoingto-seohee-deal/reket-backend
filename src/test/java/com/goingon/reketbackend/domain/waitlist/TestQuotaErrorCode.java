package com.goingon.reketbackend.domain.waitlist;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * A의 QuotaErrorCode가 아직 없어 한도 초과 예외를 흉내 내기 위한 테스트 전용 코드.
 * TODO: A의 quota 도메인 머지 후 QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED로 교체하고 이 파일 삭제 (#16)
 */
public enum TestQuotaErrorCode implements ErrorCode {

    PURCHASE_LIMIT_EXCEEDED;

    @Override
    public String getCode() {
        return name();
    }

    @Override
    public String getMessage() {
        return "1인당 구매 가능 수량을 초과했습니다.";
    }

    @Override
    public HttpStatus getHttpStatus() {
        return HttpStatus.CONFLICT;
    }
}
