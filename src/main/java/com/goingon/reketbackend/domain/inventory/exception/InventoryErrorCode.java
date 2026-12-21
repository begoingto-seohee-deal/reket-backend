package com.goingon.reketbackend.domain.inventory.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum InventoryErrorCode implements ErrorCode {

    //재고 데이터가 존재하지 않는 경우
    INVENTORY_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "재고 정보를 찾을 수 없습니다."
    ),

    INVALID_STOCK_QUANTITY(
        HttpStatus.BAD_REQUEST,
        "재고 수량은 1개 이상이어야 합니다."
    ),

    INSUFFICIENT_STOCK(
        HttpStatus.CONFLICT,
        "구매 가능한 재고가 부족합니다."
    ),

    INSUFFICIENT_PENDING_STOCK(
        HttpStatus.CONFLICT,
        "배정 가능한 보류 재고가 부족합니다."
    ),

    // 임시 확보 재고 부족
    INSUFFICIENT_HOLD_STOCK(
        HttpStatus.CONFLICT,
        "임시 확보된 재고가 부족합니다."
    ),

    // 확정 재고 부족
    INSUFFICIENT_CONFIRMED_STOCK(
        HttpStatus.CONFLICT,
        "확정된 재고가 부족합니다."
    ),

    // 중복 재고 이동
    DUPLICATE_STOCK_MOVEMENT(
        HttpStatus.CONFLICT,
        "이미 처리된 재고 이동입니다."
    ),

    // 재고 변경 실패
    INVENTORY_UPDATE_FAILED(
        HttpStatus.CONFLICT,
        "재고 변경에 실패했습니다."
    ),

    // 대기 순번 발급 실패
    WAITLIST_SEQUENCE_UPDATE_FAILED(
        HttpStatus.CONFLICT,
        "대기 순번 발급에 실패했습니다."
    );


    private final HttpStatus httpStatus;
    private final String message;

    @Override
    public String getCode() {
        return name();
    }
}
