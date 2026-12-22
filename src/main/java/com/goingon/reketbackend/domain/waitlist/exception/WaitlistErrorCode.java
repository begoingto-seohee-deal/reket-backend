package com.goingon.reketbackend.domain.waitlist.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum WaitlistErrorCode implements ErrorCode {

    WAITLIST_NOT_FOUND(HttpStatus.NOT_FOUND, "대기 신청을 찾을 수 없습니다."),
    WAITLIST_ACCESS_DENIED(HttpStatus.FORBIDDEN, "대기 신청에 대한 권한이 없습니다."),
    WAITLIST_NOT_ACTIVE(HttpStatus.CONFLICT, "진행 중인 대기 신청이 아닙니다."),
    NO_REMAINING_QUANTITY(HttpStatus.CONFLICT, "변경할 수 있는 미배정 수량이 없습니다."),
    INVALID_DECREASE_QUANTITY(HttpStatus.BAD_REQUEST, "변경할 수량은 현재 미배정 수량보다 작아야 합니다."),
    SALE_NOT_STARTED(HttpStatus.CONFLICT, "판매 시작 전에는 대기 신청할 수 없습니다."),
    SALE_ENDED(HttpStatus.CONFLICT, "판매가 종료되어 대기 신청할 수 없습니다."),
    STOCK_AVAILABLE_FOR_PURCHASE(HttpStatus.CONFLICT, "구매 가능한 재고가 있습니다. 대기 신청 대신 구매해 주세요."),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Idempotency-Key 헤더가 필요합니다. (1~100자)"),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 Idempotency-Key로 다른 요청이 이미 처리되었습니다."),
    WAITLIST_CONCURRENTLY_MODIFIED(HttpStatus.CONFLICT, "대기 신청이 다른 요청으로 변경되었습니다. 다시 시도해 주세요.");

    private final HttpStatus httpStatus;
    private final String message;

    WaitlistErrorCode(HttpStatus httpStatus, String message) {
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
