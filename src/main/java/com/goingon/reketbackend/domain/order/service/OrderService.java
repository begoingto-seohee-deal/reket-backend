package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderSearchRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.dto.response.OrderDetailResponse;
import com.goingon.reketbackend.domain.order.dto.response.OrderSummaryResponse;
import com.goingon.reketbackend.global.response.PageResponse;

public interface OrderService {

    // 선착순 주문 생성 (상품별 부분 확보, 10분 임시 확보)
    CreateOrderResult create(Long userId, Long eventId, CreateOrderRequest request, String idempotencyKey);

    // 구매 확정
    OrderDetailResponse confirm(Long userId, Long orderId);

    // 주문 전체 취소
    OrderDetailResponse cancel(Long userId, Long orderId);

    OrderDetailResponse getOrder(Long userId, Long orderId);

    PageResponse<OrderSummaryResponse> getMyOrders(Long userId, OrderSearchRequest request);
}
