package com.goingon.reketbackend.domain.order.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum OrderErrorCode implements ErrorCode {
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Idempotency-Key 헤더가 필요합니다. (1~100자)"),
    RESERVED_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "ALLOCATION:으로 시작하는 Idempotency-Key는 사용할 수 없습니다."),
    IDEMPOTENCY_KEY_CONFLICT(HttpStatus.CONFLICT, "같은 Idempotency-Key로 다른 주문이 이미 처리되었거나 처리 중입니다."),
    DUPLICATE_ORDER_ITEM(HttpStatus.BAD_REQUEST, "같은 상품을 중복해서 주문할 수 없습니다."),
    INVALID_ORDER_ITEM(HttpStatus.BAD_REQUEST, "해당 판매 이벤트의 상품이 아닙니다."),
    EVENT_NOT_ON_SALE(HttpStatus.CONFLICT, "판매 시간이 아닙니다."),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "존재하지 않는 주문입니다."),
    ORDER_ACCESS_DENIED(HttpStatus.FORBIDDEN, "본인의 주문만 처리할 수 있습니다."),
    ORDER_EXPIRED(HttpStatus.CONFLICT, "구매 확정 시간이 만료된 주문입니다."),
    INVALID_ORDER_STATUS(HttpStatus.CONFLICT, "현재 주문 상태에서는 처리할 수 없습니다."),
    CANCEL_DEADLINE_PASSED(HttpStatus.CONFLICT, "주문 취소 기한이 지났습니다.");

    private final HttpStatus httpStatus;
    private final String message;

    @Override
    public String getCode() {
        return name();
    }
}
