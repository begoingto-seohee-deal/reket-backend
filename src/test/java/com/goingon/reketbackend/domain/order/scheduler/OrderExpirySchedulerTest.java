package com.goingon.reketbackend.domain.order.scheduler;

import com.goingon.reketbackend.domain.order.service.OrderService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.stream.LongStream;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OrderExpirySchedulerTest {

    private static final int SIZE = OrderExpiryScheduler.BATCH_SIZE;

    @Mock
    private OrderService orderService;
    @InjectMocks
    private OrderExpiryScheduler scheduler;

    @Test
    @DisplayName("만료 대상을 마지막 주문 ID 다음부터 끝까지 순회한다")
    void pagesThroughExpiredOrders() {
        given(orderService.findExpiredOrderIds(0, SIZE)).willReturn(LongStream.rangeClosed(1, SIZE).boxed().toList());
        given(orderService.findExpiredOrderIds(SIZE, SIZE)).willReturn(List.of(700L));

        scheduler.expireOrders();

        verify(orderService, times(SIZE + 1)).expire(anyLong());
        verify(orderService, never()).findExpiredOrderIds(700L, SIZE);
    }

    @Test
    @DisplayName("한 주문의 만료가 실패해도 다음 주문을 계속 처리한다")
    void continuesAfterFailure() {
        given(orderService.findExpiredOrderIds(0, SIZE)).willReturn(List.of(1L, 2L, 3L));
        given(orderService.expire(2L)).willThrow(new IllegalStateException("boom"));

        scheduler.expireOrders();

        verify(orderService).expire(1L);
        verify(orderService).expire(3L);
    }
}
