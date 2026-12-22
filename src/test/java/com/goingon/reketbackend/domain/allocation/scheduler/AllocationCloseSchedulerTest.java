package com.goingon.reketbackend.domain.allocation.scheduler;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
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
class AllocationCloseSchedulerTest {

    @Mock
    private AllocationService allocationService;

    @InjectMocks
    private AllocationCloseScheduler scheduler;

    @Test
    @DisplayName("마감 대상 상품을 페이지 단위로 끝까지 순회한다")
    void pagesThroughClosableProducts() {
        int size = AllocationCloseScheduler.BATCH_SIZE;
        given(allocationService.findClosableProductIds(0, size))
                .willReturn(LongStream.rangeClosed(1, size).boxed().toList());
        given(allocationService.findClosableProductIds(size, size)).willReturn(List.of(900L));

        scheduler.closeExpiredProducts();

        verify(allocationService, times(size + 1)).close(anyLong());
        verify(allocationService, never()).findClosableProductIds(900L, size);
    }

    @Test
    @DisplayName("한 상품의 마감 처리가 실패해도 다음 상품을 계속 처리한다")
    void continuesAfterFailure() {
        given(allocationService.findClosableProductIds(0, AllocationCloseScheduler.BATCH_SIZE))
                .willReturn(List.of(1L, 2L, 3L));
        given(allocationService.close(2L)).willThrow(new IllegalStateException("boom"));

        scheduler.closeExpiredProducts();

        verify(allocationService).close(1L);
        verify(allocationService).close(3L);
    }
}
