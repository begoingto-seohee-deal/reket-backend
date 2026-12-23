package com.goingon.reketbackend.domain.store.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum StoreErrorCode implements ErrorCode {

    STORE_NOT_FOUND(HttpStatus.NOT_FOUND, "상점을 찾을 수 없습니다."),
    STORE_ACCESS_DENIED(HttpStatus.FORBIDDEN, "상점에 대한 권한이 없습니다."),
    STORE_HAS_OPEN_EVENTS(HttpStatus.CONFLICT, "진행 중이거나 예정된 판매 이벤트, 또는 구매 확정 기한이 남은 배정이 있어 상점을 삭제할 수 없습니다. 재배정 마감 3시간 10분 뒤부터 삭제할 수 있습니다.");

    private final HttpStatus httpStatus;
    private final String message;

    StoreErrorCode(HttpStatus httpStatus, String message) {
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
