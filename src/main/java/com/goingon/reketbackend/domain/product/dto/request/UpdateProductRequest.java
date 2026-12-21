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
    // 상품 테이블에 변경할 항목이 있는지 확인
    public boolean hasProductChanges() {
        return name != null
            || description != null
            || imageUrl != null
            || price != null
            || purchaseLimit != null;
    }

    // 판매 시작 이후 변경이 제한되는 항목
    public boolean hasRestrictedFields() {
        return price != null
            || purchaseLimit != null
            || initialStock != null;
    }

    // 수정 요청이 비어 있는지 확인
    public boolean hasChanges() {
        return hasProductChanges() || initialStock != null;
    }

}
