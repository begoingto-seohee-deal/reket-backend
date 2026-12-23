package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.allocation.service.WaitlistOrderCreator.WaitlistOrderCommand;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.order.entity.Order;
import com.goingon.reketbackend.domain.order.entity.OrderItem;
import com.goingon.reketbackend.domain.order.entity.OrderStatus;
import com.goingon.reketbackend.domain.order.entity.OrderType;
import com.goingon.reketbackend.domain.order.mapper.OrderMapper;
import com.goingon.reketbackend.domain.product.dto.response.ProductDetailResponse;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class WaitlistOrderCreatorImplTest {

    private static final LocalDateTime ALLOCATED_AT = LocalDateTime.of(2026, 12, 24, 10, 0);
    private static final LocalDateTime EXPIRES_AT = ALLOCATED_AT.plusHours(3);
    private static final LocalDateTime CONFIRMED_AT = ALLOCATED_AT.plusMinutes(30);
    private static final WaitlistOrderCommand COMMAND =
        new WaitlistOrderCommand(7L, 99L, 3L, 2, ALLOCATED_AT, EXPIRES_AT, CONFIRMED_AT);

    @Mock
    private OrderMapper orderMapper;
    @Mock
    private ProductService productService;
    @Mock
    private InventoryService inventoryService;
    @Mock
    private QuotaService quotaService;
    @InjectMocks
    private WaitlistOrderCreatorImpl creator;

    @Test
    @DisplayName("한도 → 주문·주문 상품 → 재고 순서로 처리하고, 배정 값으로 WAITLIST·CONFIRMED 주문을 만든다")
    void createsConfirmedWaitlistOrder() {
        givenProduct();
        willAnswer(inv -> { ReflectionTestUtils.setField((Object) inv.getArgument(0), "orderId", 500L); return 1; })
            .given(orderMapper).insertOrder(any());
        willAnswer(inv -> { ReflectionTestUtils.setField((Object) inv.getArgument(0), "orderItemId", 800L); return 1; })
            .given(orderMapper).insertItem(any());

        Long orderId = creator.createWaitlistOrder(COMMAND);

        assertThat(orderId).isEqualTo(500L);
        InOrder order = inOrder(quotaService, orderMapper, inventoryService);
        order.verify(quotaService).moveHeldToConfirmed(3L, 7L, 2);
        order.verify(orderMapper).insertOrder(any());
        order.verify(orderMapper).insertItem(any());
        order.verify(inventoryService).confirmOrderHold(3L, 500L, 800L, 2);

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insertOrder(orderCaptor.capture());
        Order saved = orderCaptor.getValue();
        assertThat(saved.getOrderType()).isEqualTo(OrderType.WAITLIST);
        assertThat(saved.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(saved.getEventId()).isEqualTo(1L);
        assertThat(saved.getTotalPrice()).isEqualTo(6000L);
        assertThat(saved.getReservedAt()).isEqualTo(ALLOCATED_AT);
        assertThat(saved.getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(saved.getConfirmedAt()).isEqualTo(CONFIRMED_AT);
        assertThat(saved.getIdempotencyKey()).isEqualTo("ALLOCATION:99");

        ArgumentCaptor<OrderItem> itemCaptor = ArgumentCaptor.forClass(OrderItem.class);
        verify(orderMapper).insertItem(itemCaptor.capture());
        assertThat(itemCaptor.getValue().getAllocationId()).isEqualTo(99L);
        assertThat(itemCaptor.getValue().getQuantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("한도 이동이 실패하면 주문을 만들지 않고 예외를 그대로 올려 배정 확정까지 롤백되게 한다")
    void quotaFailureStopsBeforeOrder() {
        givenProduct();
        willThrow(new BusinessException(QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY))
            .given(quotaService).moveHeldToConfirmed(3L, 7L, 2);

        assertThatThrownBy(() -> creator.createWaitlistOrder(COMMAND)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(orderMapper, inventoryService);
    }

    @Test
    @DisplayName("같은 배정의 주문이 이미 있으면(UNIQUE 위반) 정합성 오류로 보고 재고는 옮기지 않는다")
    void duplicateOrderIsIntegrityError() {
        givenProduct();
        given(orderMapper.insertOrder(any())).willThrow(new DuplicateKeyException("uk_orders_idempotency"));

        assertThatThrownBy(() -> creator.createWaitlistOrder(COMMAND))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("allocationId=99");
        verify(inventoryService, never()).confirmOrderHold(anyLong(), anyLong(), anyLong(), anyInt());
    }

    private void givenProduct() {
        given(productService.getProductDetail(3L)).willReturn(
            new ProductDetailResponse(3L, 1L, "블루베리 모찌", "설명", null, 3000L, 5, 0));
    }
}
