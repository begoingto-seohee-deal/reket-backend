package com.goingon.reketbackend.domain.allocation.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AllocationErrorCode implements ErrorCode {

    ALLOCATION_NOT_FOUND(HttpStatus.NOT_FOUND, "배정 내역을 찾을 수 없습니다."),
    ALLOCATION_ACCESS_DENIED(HttpStatus.FORBIDDEN, "배정 내역에 대한 권한이 없습니다."),
    ALLOCATION_NOT_RESERVED(HttpStatus.CONFLICT, "이미 확정·거절·만료된 배정입니다."),
    ALLOCATION_EXPIRED(HttpStatus.CONFLICT, "구매 확정 기한이 지난 배정입니다."),
    ALLOCATION_CONFIRM_NOT_AVAILABLE(HttpStatus.NOT_IMPLEMENTED, "배정 상품 구매 확정은 주문 기능 연동 후 사용할 수 있습니다.");

    private final HttpStatus httpStatus;
    private final String message;

    AllocationErrorCode(HttpStatus httpStatus, String message) {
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
