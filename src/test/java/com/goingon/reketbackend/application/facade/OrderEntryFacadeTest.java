package com.goingon.reketbackend.application.facade;

import com.goingon.reketbackend.domain.admission.exception.AdmissionErrorCode;
import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.service.OrderService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 주문 생성 파사드는 입장 확인 → 주문 생성 순서만 조율한다 (#110).
 */
class OrderEntryFacadeTest {

    private static final CreateOrderRequest REQUEST = new CreateOrderRequest(List.of(new OrderItemRequest(1L, 1)));

    private AdmissionService admissionService;
    private OrderService orderService;
    private OrderEntryFacade facade;

    @BeforeEach
    void setUp() {
        admissionService = mock(AdmissionService.class);
        orderService = mock(OrderService.class);
        facade = new OrderEntryFacade(admissionService, orderService);
    }

    @Test
    @DisplayName("입장을 먼저 확인하고 주문을 만든다")
    void validatesBeforeCreating() {
        facade.create(10L, 1L, REQUEST, "key");

        InOrder order = inOrder(admissionService, orderService);
        order.verify(admissionService).validateAdmission(1L, 10L);
        order.verify(orderService).create(10L, 1L, REQUEST, "key");
    }

    @Test
    @DisplayName("입장 확인이 실패하면 주문 서비스를 부르지 않는다")
    void doesNotCreateWhenNotAdmitted() {
        willThrow(new BusinessException(AdmissionErrorCode.ADMISSION_REQUIRED))
                .given(admissionService).validateAdmission(1L, 10L);

        assertThatThrownBy(() -> facade.create(10L, 1L, REQUEST, "key"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(AdmissionErrorCode.ADMISSION_REQUIRED);
        verify(orderService, never()).create(anyLong(), anyLong(), any(), anyString());
    }
}
