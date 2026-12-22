package com.goingon.reketbackend.domain.allocation.scheduler;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.global.exception.BusinessException;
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
class PendingAllocationSchedulerTest {

    @Mock
    private InventoryService inventoryService;

    @Mock
    private AllocationService allocationService;

    @InjectMocks
    private PendingAllocationScheduler scheduler;

    @Test
    @DisplayName("보류 재고 상품을 페이지 단위로 끝까지 순회한다 (다음 페이지는 마지막 상품 ID 다음부터)")
    void pagesThroughPendingProducts() {
        int size = PendingAllocationScheduler.BATCH_SIZE;
        List<Long> firstPage = LongStream.rangeClosed(1, size).boxed().toList();
        given(inventoryService.findPendingProductIds(0, size)).willReturn(firstPage);
        given(inventoryService.findPendingProductIds(size, size)).willReturn(List.of(500L));

        scheduler.allocatePendingStock();

        verify(allocationService, times(size + 1)).allocate(anyLong());
        verify(allocationService).allocate(500L);
        verify(inventoryService, never()).findPendingProductIds(500L, size);
    }

    @Test
    @DisplayName("한 상품의 배정이 실패해도 다음 상품을 계속 처리한다")
    void continuesAfterFailure() {
        given(inventoryService.findPendingProductIds(0, PendingAllocationScheduler.BATCH_SIZE))
                .willReturn(List.of(1L, 2L, 3L));
        given(allocationService.allocate(2L)).willThrow(new BusinessException(InventoryErrorCode.INVENTORY_NOT_FOUND));

        scheduler.allocatePendingStock();

        verify(allocationService).allocate(1L);
        verify(allocationService).allocate(3L);
    }
}
