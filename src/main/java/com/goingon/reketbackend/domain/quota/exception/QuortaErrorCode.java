package com.goingon.reketbackend.domain.quota.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum QuortaErrorCode implements ErrorCode {

    // 사용자별 상품 구매 한도 초과
    PURCHASE_LIMIT_EXCEEDED(
        HttpStatus.CONFLICT,
        "상품별 구매 가능 수량을 초과했습니다."
    ),

    // 유효하지 않은 한도 변경 수량
    INVALID_QUOTA_QUANTITY(
        HttpStatus.BAD_REQUEST,
        "한도 변경 수량은 1개 이상이어야 합니다."
    ),

    // 대기 수량 부족
    INSUFFICIENT_WAITING_QUANTITY(
        HttpStatus.CONFLICT,
        "대기 중인 수량이 부족합니다."
    ),

    // 임시 확보 수량 부족
    INSUFFICIENT_HELD_QUANTITY(
        HttpStatus.CONFLICT,
        "임시 확보된 수량이 부족합니다."
    ),

    // 구매 확정 수량 부족
    INSUFFICIENT_CONFIRMED_QUANTITY(
        HttpStatus.CONFLICT,
        "구매 확정된 수량이 부족합니다."
    ),

    // 사용자별 상품 한도 변경 실패
    QUOTA_UPDATE_FAILED(
        HttpStatus.CONFLICT,
        "구매 한도 변경에 실패했습니다."
    );

    private final HttpStatus httpStatus;
    private final String message;


    @Override
    public String getCode() {
        return name();
    }
}
