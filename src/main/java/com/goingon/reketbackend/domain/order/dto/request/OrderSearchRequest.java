package com.goingon.reketbackend.domain.order.dto.request;

import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public record OrderSearchRequest(
    OrderStatus status,

    @Min(value = 1, message = "페이지는 1 이상이어야 합니다.")
    Integer page,

    @Min(value = 1, message = "조회 개수는 1 이상이어야 합니다.")
    @Max(value = 100, message = "조회 개수는 100 이하여야 합니다.")
    Integer size
) {
    public OrderSearchRequest {
        page = page == null ? 1 : page;
        size = size == null ? 20 : size;
    }

    public long offset() {
        return (long) (page - 1) * size;
    }
}
