package com.goingon.reketbackend.domain.order.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record OrderItemRequest(
    @NotNull(message = "상품 ID는 필수입니다.")
    @Positive(message = "상품 ID가 올바르지 않습니다.")
    Long productId,

    @NotNull(message = "수량은 필수입니다.")
    @Min(value = 1, message = "수량은 1 이상이어야 합니다.")
    Integer quantity
) {
}
