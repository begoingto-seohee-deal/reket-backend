package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.OrderReturnReason;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderSearchRequest;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResponse;
import com.goingon.reketbackend.domain.order.dto.response.CreateOrderResult;
import com.goingon.reketbackend.domain.order.dto.response.OrderDetailResponse;
import com.goingon.reketbackend.domain.order.dto.response.OrderItemResponse;
import com.goingon.reketbackend.domain.order.dto.response.OrderSummaryResponse;
import com.goingon.reketbackend.domain.order.dto.response.ReservedItemResponse;
import com.goingon.reketbackend.domain.order.dto.response.SellerOrderResponse;
import com.goingon.reketbackend.domain.order.entity.Order;
import com.goingon.reketbackend.domain.order.entity.OrderItem;
import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;
import com.goingon.reketbackend.domain.order.entity.UnreservedReason;
import com.goingon.reketbackend.domain.order.exception.OrderErrorCode;
import com.goingon.reketbackend.domain.order.mapper.OrderMapper;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private static final long HOLD_MINUTES = 10; // POL-ORD-006 임시 확보 시간

    private final OrderMapper orderMapper;
    private final EventService eventService;
    private final StoreService storeService;
    private final ProductService productService;
    private final InventoryService inventoryService;
    private final QuotaService quotaService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Override
    @Transactional
    public CreateOrderResult create(Long userId, Long eventId, CreateOrderRequest request, String idempotencyKey) {
        // 1. 같은 키로 이미 만든 주문이면 처음 결과를 돌려준다.
        Order existing = orderMapper.findByUserIdAndIdempotencyKey(userId, idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getEventId().equals(eventId)) {
                throw new BusinessException(OrderErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            }
            return new CreateOrderResult(false, toReplayResponse(existing));
        }

        // 2. 판매 기간과 상품 검증 (잠금 전 읽기, 시작 정각부터 가능·종료 정각부터 불가)
        EventDetailResponse event = eventService.getEventDetail(eventId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(event.getStartAt()) || !now.isBefore(event.getEndAt())) {
            throw new BusinessException(OrderErrorCode.EVENT_NOT_ON_SALE);
        }
        List<OrderItemRequest> items = sortedDistinctItems(request.items());
        List<ProductDetailResponse> products = new ArrayList<>(items.size());
        for (OrderItemRequest item : items) {
            ProductDetailResponse product = productService.getProductDetail(item.productId());
            if (!product.eventId().equals(eventId)) {
                throw new BusinessException(OrderErrorCode.INVALID_ORDER_ITEM);
            }
            products.add(product);
        }

        // 3. 잠금 순서: 재고(product_id 오름차순) → 한도(product_id 오름차순)
        int[] available = new int[items.size()];
        for (int i = 0; i < items.size(); i++) {
            available[i] = inventoryService.lockByProductId(items.get(i).productId()).availableStock();
        }
        int[] remaining = new int[items.size()];
        for (int i = 0; i < items.size(); i++) {
            // 품절이면 확보할 수 없으니 한도를 보지 않는다(0으로 둔다). 재고를 잠근 채 한도 행을 만들고 커밋하지 않게 한다.
            if (available[i] > 0) {
                remaining[i] = quotaService.lockAndGetRemaining(items.get(i).productId(), userId);
            }
        }

        // 4. 상품별 확보 수량 = min(요청, 판매 가능 재고, 잔여 한도) (추가 정책 12번: 초과분만 미확보)
        int[] reserved = new int[items.size()];
        long totalPrice = 0;
        for (int i = 0; i < items.size(); i++) {
            reserved[i] = Math.min(items.get(i).quantity(), Math.min(available[i], remaining[i]));
            totalPrice += reserved[i] * products.get(i).price();
        }

        if (allZero(reserved)) {
            // 하나도 확보하지 못하면 주문을 만들지 않는다.
            return new CreateOrderResult(false, new CreateOrderResponse(
                null, null, null, null, 0,
                itemResults(items, products, available, remaining, reserved)));
        }

        // 5. 주문 생성 후 상품별 재고·한도 이동
        Order order = Order.builder()
            .userId(userId)
            .eventId(eventId)
            .orderType(OrderType.FIRST_COME)
            .totalPrice(totalPrice)
            .reservedAt(now)
            .expiresAt(now.plusMinutes(HOLD_MINUTES))
            .idempotencyKey(idempotencyKey)
            .build();
        try {
            orderMapper.insertOrder(order);
        } catch (DuplicateKeyException e) {
            // 같은 키의 동시 요청이 먼저 커밋했다.
            throw new BusinessException(OrderErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }

        for (int i = 0; i < items.size(); i++) {
            if (reserved[i] == 0) {
                continue;
            }
            ProductDetailResponse product = products.get(i);
            OrderItem orderItem = OrderItem.builder()
                .orderId(order.getOrderId())
                .productId(product.productId())
                .productName(product.name())
                .quantity(reserved[i])
                .unitPrice(product.price())
                .build();
            orderMapper.insertItem(orderItem);
            inventoryService.reserveForOrder(product.productId(), order.getOrderId(),
                orderItem.getOrderItemId(), reserved[i]);
            quotaService.addHeld(product.productId(), userId, reserved[i]);
        }

        return new CreateOrderResult(true, new CreateOrderResponse(
            order.getOrderId(), OrderStatus.RESERVED, order.getReservedAt(), order.getExpiresAt(),
            totalPrice, itemResults(items, products, available, remaining, reserved)));
    }

    @Override
    @Transactional
    public OrderDetailResponse confirm(Long userId, Long orderId) {
        Order order = loadOwnedOrder(userId, orderId);
        List<OrderItem> items = orderMapper.findItemsByOrderId(orderId);
        Order locked = lockOrder(order, items);
        LocalDateTime now = LocalDateTime.now(clock);

        switch (locked.getStatus()) {
            case CONFIRMED -> {
                return toDetail(locked, items, now); // 중복 확정은 같은 결과
            }
            case EXPIRED -> throw new BusinessException(OrderErrorCode.ORDER_EXPIRED);
            case CANCELLED -> throw new BusinessException(OrderErrorCode.INVALID_ORDER_STATUS);
            case RESERVED -> {
                if (locked.isExpiredAt(now)) {
                    throw new BusinessException(OrderErrorCode.ORDER_EXPIRED);
                }
            }
        }

        if (orderMapper.confirm(orderId, now) != 1) {
            throw new IllegalStateException("주문 확정 행 수가 올바르지 않습니다. orderId=" + orderId);
        }
        for (OrderItem item : items) {
            inventoryService.confirmOrderHold(item.getProductId(), orderId, item.getOrderItemId(), item.getQuantity());
            quotaService.moveHeldToConfirmed(item.getProductId(), userId, item.getQuantity());
        }
        return getDetail(orderId, items, now);
    }

    @Override
    @Transactional
    public OrderDetailResponse cancel(Long userId, Long orderId) {
        Order order = loadOwnedOrder(userId, orderId);
        List<OrderItem> items = orderMapper.findItemsByOrderId(orderId);
        Order locked = lockOrder(order, items);
        LocalDateTime now = LocalDateTime.now(clock);

        OrderReturnReason reason;
        switch (locked.getStatus()) {
            case CANCELLED -> {
                return toDetail(locked, items, now); // 중복 취소는 같은 결과
            }
            case EXPIRED -> throw new BusinessException(OrderErrorCode.ORDER_EXPIRED);
            case RESERVED -> {
                if (locked.isExpiredAt(now)) {
                    throw new BusinessException(OrderErrorCode.ORDER_EXPIRED);
                }
                reason = OrderReturnReason.CANCELLED_RESERVED;
            }
            case CONFIRMED -> {
                // 취소 기한 정각부터 불가
                if (!now.isBefore(locked.getCancelDeadlineAt())) {
                    throw new BusinessException(OrderErrorCode.CANCEL_DEADLINE_PASSED);
                }
                reason = OrderReturnReason.CANCELLED_CONFIRMED;
            }
            default -> throw new IllegalStateException("알 수 없는 주문 상태입니다. status=" + locked.getStatus());
        }

        if (orderMapper.cancel(orderId, locked.getStatus().name(), now) != 1) {
            throw new IllegalStateException("주문 취소 행 수가 올바르지 않습니다. orderId=" + orderId);
        }
        for (OrderItem item : items) {
            inventoryService.returnOrderToPending(item.getProductId(), orderId, item.getOrderItemId(),
                item.getQuantity(), reason);
            if (reason == OrderReturnReason.CANCELLED_CONFIRMED) {
                quotaService.releaseConfirmed(item.getProductId(), userId, item.getQuantity());
            } else {
                quotaService.releaseHeld(item.getProductId(), userId, item.getQuantity());
            }
            // 반환 재고는 pending에 두고, 대기 배정은 커밋 후 이벤트로 시작한다(POL-ORD-010).
            eventPublisher.publishEvent(new StockReturnedEvent(item.getProductId()));
        }
        return getDetail(orderId, items, now);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findExpiredOrderIds(long afterOrderId, int limit) {
        return orderMapper.findExpiredIds(LocalDateTime.now(clock), afterOrderId, limit);
    }

    @Override
    @Transactional
    public boolean expire(Long orderId) {
        Order order = orderMapper.findById(orderId).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.RESERVED) {
            return false;
        }
        List<OrderItem> items = orderMapper.findItemsByOrderId(orderId);
        Order locked = lockOrder(order, items);
        LocalDateTime now = LocalDateTime.now(clock);
        // 잠금을 기다리는 동안 확정·취소·만료됐거나 아직 만료 전이면 할 일이 없다.
        if (locked.getStatus() != OrderStatus.RESERVED || !locked.isExpiredAt(now)) {
            return false;
        }

        if (orderMapper.expire(orderId, now) != 1) {
            throw new IllegalStateException("주문 만료 행 수가 올바르지 않습니다. orderId=" + orderId);
        }
        for (OrderItem item : items) {
            inventoryService.returnOrderToPending(item.getProductId(), orderId, item.getOrderItemId(),
                item.getQuantity(), OrderReturnReason.EXPIRED);
            quotaService.releaseHeld(item.getProductId(), locked.getUserId(), item.getQuantity());
            // 취소와 같다: 반환 재고는 pending에 두고, 대기 배정은 커밋 후 이벤트로 시작한다(POL-ORD-010).
            eventPublisher.publishEvent(new StockReturnedEvent(item.getProductId()));
        }
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public OrderDetailResponse getOrder(Long userId, Long orderId) {
        Order order = loadOwnedOrder(userId, orderId);
        return toDetail(order, orderMapper.findItemsByOrderId(orderId), LocalDateTime.now(clock));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<OrderSummaryResponse> getMyOrders(Long userId, OrderSearchRequest request) {
        LocalDateTime now = LocalDateTime.now(clock);
        long total = orderMapper.countMyOrders(userId, request, now);
        List<OrderSummaryResponse> content = total == 0
            ? List.of()
            : orderMapper.findMyOrders(userId, request, now);
        return PageResponse.of(content, request.page(), request.size(), total);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<SellerOrderResponse> getEventOrders(Long userId, Long eventId, OrderSearchRequest request) {
        EventDetailResponse event = eventService.getEventDetail(eventId);
        storeService.validateOwner(event.getStoreId(), userId);

        LocalDateTime now = LocalDateTime.now(clock);
        long total = orderMapper.countByEventId(eventId, request, now);
        List<Order> orders = total == 0 ? List.of() : orderMapper.findByEventId(eventId, request, now);
        return PageResponse.of(toSellerOrders(orders, now), request.page(), request.size(), total);
    }

    // 주문마다 상품을 따로 조회하지 않고 한 페이지 분량을 한 번에 읽는다.
    private List<SellerOrderResponse> toSellerOrders(List<Order> orders, LocalDateTime now) {
        if (orders.isEmpty()) {
            return List.of();
        }
        List<Long> orderIds = orders.stream().map(Order::getOrderId).toList();
        Map<Long, List<OrderItemResponse>> itemsByOrderId = orderMapper.findItemsByOrderIds(orderIds).stream()
            .collect(Collectors.groupingBy(OrderItem::getOrderId,
                Collectors.mapping(OrderServiceImpl::toItemResponse, Collectors.toList())));
        return orders.stream()
            .map(order -> new SellerOrderResponse(order.getOrderId(), order.getOrderType(), order.displayStatus(now),
                order.getTotalPrice(), order.getReservedAt(), order.getExpiresAt(), order.getConfirmedAt(),
                order.getCancelledAt(), itemsByOrderId.getOrDefault(order.getOrderId(), List.of())))
            .toList();
    }

    private Order loadOwnedOrder(Long userId, Long orderId) {
        Order order = orderMapper.findById(orderId)
            .orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
        if (!order.isOwnedBy(userId)) {
            throw new BusinessException(OrderErrorCode.ORDER_ACCESS_DENIED);
        }
        return order;
    }

    /**
     * 잠금 순서: 재고 → 한도 → 주문 (상품은 product_id 오름차순).
     * 주문 행은 잠금 읽기로 다시 읽어 동시 확정·취소·만료 중 한 요청만 상태를 바꾸게 한다.
     */
    private Order lockOrder(Order order, List<OrderItem> items) {
        for (OrderItem item : items) {
            inventoryService.lockByProductId(item.getProductId());
        }
        for (OrderItem item : items) {
            quotaService.lockOrCreate(item.getProductId(), order.getUserId());
        }
        return orderMapper.findByIdForUpdate(order.getOrderId())
            .orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
    }

    private OrderDetailResponse getDetail(Long orderId, List<OrderItem> items, LocalDateTime now) {
        Order order = orderMapper.findByIdForUpdate(orderId)
            .orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
        return toDetail(order, items, now);
    }

    private static List<OrderItemRequest> sortedDistinctItems(List<OrderItemRequest> items) {
        Set<Long> seen = new HashSet<>();
        for (OrderItemRequest item : items) {
            if (!seen.add(item.productId())) {
                throw new BusinessException(OrderErrorCode.DUPLICATE_ORDER_ITEM);
            }
        }
        return items.stream()
            .sorted(Comparator.comparing(OrderItemRequest::productId))
            .toList();
    }

    private static boolean allZero(int[] values) {
        for (int value : values) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    private static List<ReservedItemResponse> itemResults(
        List<OrderItemRequest> items,
        List<ProductDetailResponse> products,
        int[] available,
        int[] remaining,
        int[] reserved
    ) {
        List<ReservedItemResponse> results = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            int requested = items.get(i).quantity();
            UnreservedReason reason = null;
            if (reserved[i] < requested) {
                // 둘 다 부족하면 더 작은 쪽(실제로 막은 쪽)이 사유다.
                reason = remaining[i] < available[i] ? UnreservedReason.LIMIT_EXCEEDED : UnreservedReason.SOLD_OUT;
            }
            ProductDetailResponse product = products.get(i);
            results.add(new ReservedItemResponse(product.productId(), product.name(), product.price(),
                requested, reserved[i], requested - reserved[i], reason));
        }
        return results;
    }

    // 재요청 응답: 저장된 확보 상품만 돌려준다 (요청 수량은 저장하지 않으므로 요청 = 확보).
    private CreateOrderResponse toReplayResponse(Order order) {
        List<ReservedItemResponse> items = orderMapper.findItemsByOrderId(order.getOrderId()).stream()
            .map(item -> new ReservedItemResponse(item.getProductId(), item.getProductName(), item.getUnitPrice(),
                item.getQuantity(), item.getQuantity(), 0, null))
            .toList();
        return new CreateOrderResponse(order.getOrderId(), order.displayStatus(LocalDateTime.now(clock)),
            order.getReservedAt(), order.getExpiresAt(), order.getTotalPrice(), items);
    }

    private static OrderDetailResponse toDetail(Order order, List<OrderItem> items, LocalDateTime now) {
        List<OrderItemResponse> itemResponses = items.stream()
            .map(OrderServiceImpl::toItemResponse)
            .toList();
        return new OrderDetailResponse(order.getOrderId(), order.getEventId(), order.getEventTitle(),
            order.getOrderType(), order.displayStatus(now), order.getTotalPrice(), order.getReservedAt(),
            order.getExpiresAt(), order.getConfirmedAt(), order.getCancelledAt(), order.getCancelDeadlineAt(),
            itemResponses);
    }

    private static OrderItemResponse toItemResponse(OrderItem item) {
        return new OrderItemResponse(item.getOrderItemId(), item.getProductId(), item.getProductName(),
            item.getUnitPrice(), item.getQuantity());
    }
}
