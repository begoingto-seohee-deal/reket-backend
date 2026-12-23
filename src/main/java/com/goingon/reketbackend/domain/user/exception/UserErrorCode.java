package com.goingon.reketbackend.domain.user.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import org.springframework.http.HttpStatus;

public enum UserErrorCode implements ErrorCode {

    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "사용자를 찾을 수 없습니다."),
    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "이미 사용 중인 이메일입니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호가 올바르지 않습니다."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    // 이미 로그인한 상태에서 비밀번호만 다시 확인하는 것이라 401이 아니다 (401은 프론트가 재로그인으로 처리)
    PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "비밀번호가 올바르지 않습니다."),
    WITHDRAWAL_STORE_EXISTS(HttpStatus.CONFLICT, "운영 중인 상점이 있어 탈퇴할 수 없습니다. 상점을 먼저 삭제해 주세요."),
    WITHDRAWAL_ACTIVE_WAITLIST(HttpStatus.CONFLICT, "진행 중인 대기 신청이 있어 탈퇴할 수 없습니다. 대기 신청을 먼저 취소해 주세요."),
    WITHDRAWAL_RESERVED_ALLOCATION(HttpStatus.CONFLICT, "확정하지 않은 배정이 있어 탈퇴할 수 없습니다. 배정을 먼저 확정하거나 거절해 주세요.");

    private final HttpStatus httpStatus;
    private final String message;

    UserErrorCode(HttpStatus httpStatus, String message) {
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
