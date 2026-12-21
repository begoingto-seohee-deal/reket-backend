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
    );

    private final HttpStatus httpStatus;
    private final String message;

    @Override
    public String getCode() {
        return name();
    }
}
