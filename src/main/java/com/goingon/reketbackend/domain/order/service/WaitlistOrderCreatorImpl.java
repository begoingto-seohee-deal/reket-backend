package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.allocation.service.WaitlistOrderCreator;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.order.entity.Order;
import com.goingon.reketbackend.domain.order.entity.OrderItem;
import com.goingon.reketbackend.domain.order.mapper.OrderMapper;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 배정 확정 시 대기 배정 구매(WAITLIST) 주문을 만든다. (5.5.9, #53)
 * <p>
 * 배정 확정 트랜잭션 안에서만 호출된다(MANDATORY). 호출 시점에 재고 행과 배정 행은 이미 잠겨 있고,
 * 배정이 RESERVED이며 만료 전임이 확인된 상태다.
 * <p>
 * 처리 순서: 한도 held → confirmed → 주문·주문 상품 INSERT → 재고 hold → confirmed.
 * 한도를 주문보다 먼저 바꾸는 이유는 공통 잠금 순서(user_product_quotas → orders/order_items)를 지키기 위해서다.
 * 재고 이동 이력 키(ORDER_CONFIRM:{orderItemId})에 주문 상품 ID가 필요해서 재고 이동은 INSERT 뒤에 한다.
 * (재고 행은 이미 잠겨 있으므로 다시 UPDATE해도 잠금 순서에 영향이 없다)
 */
@Service
@RequiredArgsConstructor
public class WaitlistOrderCreatorImpl implements WaitlistOrderCreator {

    /** 대기 배정 주문의 멱등 키 접두사. 선착순 주문 요청에서는 이 접두사로 시작하는 키를 받지 않는다. */
    public static final String IDEMPOTENCY_KEY_PREFIX = "ALLOCATION:";

    private final OrderMapper orderMapper;
    private final ProductService productService;
    private final InventoryService inventoryService;
    private final QuotaService quotaService;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Long createWaitlistOrder(WaitlistOrderCommand command) {
        ProductDetailResponse product = productService.getProductDetail(command.productId());
        int quantity = command.quantity();

        // 1. 한도: 배정 때 옮겨 둔 held를 confirmed로 (조건부 UPDATE, 부족하면 예외로 전체 롤백)
        quotaService.moveHeldToConfirmed(command.productId(), command.userId(), quantity);

        // 2. 주문·주문 상품. 가격·상품명은 확정 시점 값으로 남긴다.
        Order order = Order.confirmedWaitlist(command.userId(), product.eventId(), product.price() * quantity,
            command.allocatedAt(), command.expiresAt(), command.confirmedAt(),
            IDEMPOTENCY_KEY_PREFIX + command.allocationId());
        OrderItem item;
        try {
            orderMapper.insertOrder(order);
            item = OrderItem.builder()
                .orderId(order.getOrderId())
                .productId(command.productId())
                .allocationId(command.allocationId())
                .productName(product.name())
                .quantity(quantity)
                .unitPrice(product.price())
                .build();
            orderMapper.insertItem(item);
        } catch (DuplicateKeyException e) {
            // 배정 행을 잠그고 RESERVED를 확인한 뒤라 같은 배정의 주문이 이미 있으면 정합성 오류다.
            throw new IllegalStateException(
                "배정에 대한 주문이 이미 있습니다. allocationId=" + command.allocationId(), e);
        }

        // 3. 재고: 배정 때 확보한 hold를 confirmed로 (movement_key ORDER_CONFIRM:{orderItemId})
        inventoryService.confirmOrderHold(command.productId(), order.getOrderId(), item.getOrderItemId(), quantity);
        return order.getOrderId();
    }
}
