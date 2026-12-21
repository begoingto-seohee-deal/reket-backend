package com.goingon.reketbackend.global.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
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
     * Redis·DB 등 저장소에 연결할 수 없거나 응답이 없는 경우(예: Redis 장애 중 로그인·재발급·로그아웃).
     * 사용자 입력 문제가 아니므로 503으로 응답해 프론트가 재로그인이 아니라 재시도를 안내하게 한다.
     * <p>
     * {@code @Transactional} 메서드는 SQL 실행 전에 트랜잭션을 시작하며 DB 연결을 가져오므로,
     * DB 장애는 대부분 {@link CannotCreateTransactionException}으로 온다. (#22)
     */
    @ExceptionHandler({
            DataAccessResourceFailureException.class,
            QueryTimeoutException.class,
            CannotCreateTransactionException.class
    })
    public ResponseEntity<ErrorResponse> handleStorageUnavailable(RuntimeException e) {
        ErrorCode errorCode = CommonErrorCode.SERVICE_UNAVAILABLE;

        log.error("[{}] 저장소 연결 실패: {}", errorCode.getCode(), e.getMessage());

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ErrorResponse.of(errorCode));
    }

    @ExceptionHandler({
        IllegalStateException.class,
        IllegalArgumentException.class
    })
    public ResponseEntity<ErrorResponse> handleInternalException(RuntimeException e) {
        ErrorCode errorCode = CommonErrorCode.INTERNAL_SERVER_ERROR;

        log.error("[{}] 서버 내부 오류가 발생했습니다.", errorCode.getCode(), e);

        return ResponseEntity
            .status(errorCode.getHttpStatus())
            .body(ErrorResponse.of(errorCode));
    }
}
