package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderSearchRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.dto.response.OrderDetailResponse;
import com.goingon.reketbackend.domain.order.dto.response.OrderSummaryResponse;
import com.goingon.reketbackend.domain.order.dto.response.SellerOrderResponse;
import com.goingon.reketbackend.global.response.PageResponse;

import java.util.List;

public interface OrderService {

    // 선착순 주문 생성 (상품별 부분 확보, 10분 임시 확보)
    CreateOrderResult create(Long userId, Long eventId, CreateOrderRequest request, String idempotencyKey);

    // 구매 확정
    OrderDetailResponse confirm(Long userId, Long orderId);

    // 주문 전체 취소
    OrderDetailResponse cancel(Long userId, Long orderId);

    // 만료 대상(RESERVED, expires_at <= now) 주문 ID. 스케줄러가 afterOrderId를 옮겨 가며 끝까지 조회한다
    List<Long> findExpiredOrderIds(long afterOrderId, int limit);

    // 주문 한 건 만료 (재고·한도 반환). 이미 처리됐거나 만료 전이면 아무것도 바꾸지 않고 false
    boolean expire(Long orderId);

    OrderDetailResponse getOrder(Long userId, Long orderId);

    PageResponse<OrderSummaryResponse> getMyOrders(Long userId, OrderSearchRequest request);

    /**
     * 판매자용 이벤트 주문 목록. 이벤트가 속한 상점의 소유자만 조회할 수 있다.
     */
    PageResponse<SellerOrderResponse> getEventOrders(Long userId, Long eventId, OrderSearchRequest request);
}
