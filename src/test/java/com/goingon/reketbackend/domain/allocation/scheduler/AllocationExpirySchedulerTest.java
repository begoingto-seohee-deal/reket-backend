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
class AllocationExpirySchedulerTest {

    @Mock
    private AllocationService allocationService;

    @InjectMocks
    private AllocationExpiryScheduler scheduler;

    @Test
    @DisplayName("만료 대상을 페이지 단위로 끝까지 순회한다 (다음 페이지는 마지막 배정 ID 다음부터)")
    void pagesThroughExpiredAllocations() {
        int size = AllocationExpiryScheduler.BATCH_SIZE;
        given(allocationService.findExpiredAllocationIds(0, size))
                .willReturn(LongStream.rangeClosed(1, size).boxed().toList());
        given(allocationService.findExpiredAllocationIds(size, size)).willReturn(List.of(700L));

        scheduler.expireAllocations();

        verify(allocationService, times(size + 1)).expire(anyLong());
        verify(allocationService, never()).findExpiredAllocationIds(700L, size);
    }

    @Test
    @DisplayName("한 배정의 만료가 실패해도 다음 배정을 계속 처리한다")
    void continuesAfterFailure() {
        given(allocationService.findExpiredAllocationIds(0, AllocationExpiryScheduler.BATCH_SIZE))
                .willReturn(List.of(1L, 2L, 3L));
        given(allocationService.expire(2L)).willThrow(new IllegalStateException("boom"));

        scheduler.expireAllocations();

        verify(allocationService).expire(1L);
        verify(allocationService).expire(3L);
    }
}
