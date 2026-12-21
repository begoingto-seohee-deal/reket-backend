package com.goingon.reketbackend.domain.inventory.event;

//주문 취소 또는 만료로 재고가 반환됐음을 알리는 이벤트
public record StockReturnedEvent(
    Long productId
) {

}
