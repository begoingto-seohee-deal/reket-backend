package com.goingon.reketbackend.global.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();

        log.warn("[{}] {}",
                errorCode.getCode(),
                e.getMessage());

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ErrorResponse.of(errorCode));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleMethodArgumentNotValidException(MethodArgumentNotValidException e) {
        ErrorCode errorCode = CommonErrorCode.INVALID_INPUT;

        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = fieldError != null
                ? fieldError.getField() + ": " + fieldError.getDefaultMessage()
                : errorCode.getMessage();

        log.warn("[{}] {}", errorCode.getCode(), message);

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ErrorResponse.of(errorCode, message));
    }

    /**
     * 요청 본문을 읽을 수 없는 경우(JSON 문법 오류, 타입 불일치, 본문 누락).
     * 파싱 상세 내용은 내부 구조를 드러낼 수 있어 응답에 넣지 않는다.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadableException(HttpMessageNotReadableException e) {
        ErrorCode errorCode = CommonErrorCode.INVALID_INPUT;

        log.warn("[{}] 요청 본문을 읽을 수 없습니다: {}", errorCode.getCode(), e.getMessage());

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ErrorResponse.of(errorCode));
    }

    /**
     * 내부 서비스 호출 규약 위반 및 데이터 정합성 오류
     * 내부 오류의 상세 내용은 응답에 노출하지 않는다.
     */
    @ExceptionHandler({
        IllegalStateException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<ErrorResponse> handleInternalException(RuntimeException e) {
        ErrorCode errorCode = CommonErrorCode.INTERNAL_SERVER_ERROR;

        log.warn("[{}] {}",
            errorCode.getCode(),
            e.getMessage());

        return ResponseEntity
            .status(errorCode.getHttpStatus())
            .body(ErrorResponse.of(errorCode));
    }

    /**
     * Redis·DB 등 저장소에 연결할 수 없거나 응답이 없는 경우.
     * 사용자 입력 문제가 아니므로 503으로 응답한다.
     */
    @ExceptionHandler({
        DataAccessResourceFailureException.class,
        QueryTimeoutException.class
    })
    public ResponseEntity<ErrorResponse> handleStorageUnavailable(RuntimeException e) {
        ErrorCode errorCode = CommonErrorCode.SERVICE_UNAVAILABLE;

        log.error("[{}] 서버 내부 오류가 발생했습니다.", errorCode.getCode(), e);

        return ResponseEntity
            .status(errorCode.getHttpStatus())
            .body(ErrorResponse.of(errorCode));
    }

}
