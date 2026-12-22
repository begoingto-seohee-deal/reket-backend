package com.goingon.reketbackend.domain.order.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record CreateOrderRequest(
    @NotEmpty(message = "주문 상품은 1개 이상이어야 합니다.")
    List<@NotNull @Valid OrderItemRequest> items
) {
}
