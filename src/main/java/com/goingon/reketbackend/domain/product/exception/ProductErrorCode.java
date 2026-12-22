package com.goingon.reketbackend.domain.product.exception;

import com.goingon.reketbackend.global.exception.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum ProductErrorCode implements ErrorCode {
    PRODUCT_NOT_FOUND(
        HttpStatus.NOT_FOUND,
        "존재하지 않는 상품입니다."
    ),

    PRODUCT_REGISTRATION_CLOSED(
        HttpStatus.CONFLICT,
    "판매 시작 이후에는 상품을 등록할 수 없습니다."
    ),

    EMPTY_PRODUCT_UPDATE(
        HttpStatus.BAD_REQUEST,
        "수정할 상품 정보가 없습니다."
    ),

    PRODUCT_UPDATE_RESTRICTED(
        HttpStatus.CONFLICT,
        "판매 시작 이후에는 가격, 재고, 구매 한도를 변경할 수 없습니다."
    ),

    PRODUCT_DELETE_RESTRICTED(
        HttpStatus.CONFLICT,
        "판매 시작 이후에는 상품을 삭제할 수 없습니다."
    );

    private final HttpStatus httpStatus;
    private final String message;

    @Override
    public String getCode() {
        return name();
    }
}
