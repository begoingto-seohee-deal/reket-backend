package com.goingon.reketbackend.domain.admission.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum AdmissionErrorCode implements ErrorCode {

    ADMISSION_REQUIRED(HttpStatus.FORBIDDEN, "접속 대기열을 통과한 뒤 주문할 수 있습니다."),
    ADMISSION_NOT_ON_SALE(HttpStatus.CONFLICT, "판매 기간에만 접속 대기열에 들어갈 수 있습니다."),
    ADMISSION_NOT_ENTERED(HttpStatus.NOT_FOUND, "접속 대기열에 들어와 있지 않습니다.");

    private final HttpStatus httpStatus;
    private final String message;

    @Override
    public String getCode() {
        return name();
    }
}
