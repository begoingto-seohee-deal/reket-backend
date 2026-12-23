package com.goingon.reketbackend.domain.order.controller;

import com.goingon.reketbackend.application.facade.OrderEntryFacade;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderSearchRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResponse;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.dto.response.OrderDetailResponse;
import com.goingon.reketbackend.domain.order.dto.response.OrderSummaryResponse;
import com.goingon.reketbackend.domain.order.dto.response.SellerOrderResponse;
import com.goingon.reketbackend.domain.order.exception.OrderErrorCode;
import com.goingon.reketbackend.domain.order.service.OrderService;
import com.goingon.reketbackend.domain.order.service.WaitlistOrderCreatorImpl;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class OrderController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 100; // orders.idempotency_key VARCHAR(100)

    private final OrderService orderService;
    private final OrderEntryFacade orderEntryFacade;   // 주문 생성은 접속 대기열 입장 확인 후 (5.7, #110)

    /**
     * 주문을 만들면 201, 하나도 확보하지 못했거나 같은 Idempotency-Key 재요청이면 200.
     */
    @PostMapping("/api/v1/events/{eventId}/orders")
    public ResponseEntity<ApiResponse<CreateOrderResponse>> create(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long eventId,
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        validateIdempotencyKey(idempotencyKey);

        CreateOrderResult result = orderEntryFacade.create(userId, eventId, request, idempotencyKey);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(result.order()));
    }

    @PostMapping("/api/v1/orders/{orderId}/confirm")
    public ResponseEntity<ApiResponse<OrderDetailResponse>> confirm(@AuthenticationPrincipal Long userId,
                                                                    @PathVariable Long orderId) {
        return ResponseEntity.ok(ApiResponse.ok(orderService.confirm(userId, orderId)));
    }

    @PostMapping("/api/v1/orders/{orderId}/cancel")
    public ResponseEntity<ApiResponse<OrderDetailResponse>> cancel(@AuthenticationPrincipal Long userId,
                                                                   @PathVariable Long orderId) {
        return ResponseEntity.ok(ApiResponse.ok(orderService.cancel(userId, orderId)));
    }

    @GetMapping("/api/v1/orders")
    public ResponseEntity<ApiResponse<PageResponse<OrderSummaryResponse>>> getMyOrders(
            @AuthenticationPrincipal Long userId,
            @Valid @ModelAttribute OrderSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(orderService.getMyOrders(userId, request)));
    }

    // 판매자용 이벤트 주문 목록 (상점 소유자만)
    @GetMapping("/api/v1/events/{eventId}/orders")
    public ResponseEntity<ApiResponse<PageResponse<SellerOrderResponse>>> getEventOrders(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long eventId,
            @Valid @ModelAttribute OrderSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(orderService.getEventOrders(userId, eventId, request)));
    }

    @GetMapping("/api/v1/orders/{orderId}")
    public ResponseEntity<ApiResponse<OrderDetailResponse>> getOrder(@AuthenticationPrincipal Long userId,
                                                                     @PathVariable Long orderId) {
        return ResponseEntity.ok(ApiResponse.ok(orderService.getOrder(userId, orderId)));
    }

    private static void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()
                || idempotencyKey.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new BusinessException(OrderErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        // 대기 배정 주문이 쓰는 키와 겹치면, 그 배정을 확정할 때 UNIQUE(user_id, idempotency_key) 위반으로 영영 실패한다.
        if (idempotencyKey.startsWith(WaitlistOrderCreatorImpl.IDEMPOTENCY_KEY_PREFIX)) {
            throw new BusinessException(OrderErrorCode.RESERVED_IDEMPOTENCY_KEY);
        }
    }
}
