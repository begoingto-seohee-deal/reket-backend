package com.goingon.reketbackend.domain.product.dto.request;

import com.goingon.reketbackend.domain.product.validation.Utf8ByteLength;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

public record UpdateProductRequest(

    @Pattern(
        regexp = "(?s).*\\S.*",
        message = "상품명은 공백일 수 없습니다."
    )
    @Size(max = 100, message = "상품명은 100자 이하여야 합니다.")
    String name,

    @Utf8ByteLength(
        max = 65_535,
        message = "상품 설명은 UTF-8 기준 65,535바이트 이하여야 합니다."
    )
    String description,

    @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
    String imageUrl,

    @PositiveOrZero(message = "가격은 0원 이상이어야 합니다.")
    Long price,

    @Positive(message = "구매 한도는 1개 이상이어야 합니다.")
    Integer purchaseLimit,

    @Positive(message = "초기 재고는 1개 이상이어야 합니다.")
    Integer initialStock

) {
}
