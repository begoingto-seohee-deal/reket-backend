package com.goingon.reketbackend.domain.order.dto.response;

// created가 true일 때만 201로 응답한다. (전량 미확보·멱등 재요청은 200)
public record CreateOrderResult(
    boolean created,
    CreateOrderResponse order
) {
}
