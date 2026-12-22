package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;
import com.goingon.reketbackend.domain.allocation.entity.StockAllocation;
import com.goingon.reketbackend.domain.allocation.mapper.AllocationMapper;
import com.goingon.reketbackend.domain.allocation.service.AllocationService.AllocationResult;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.notification.service.NotificationService;
import com.goingon.reketbackend.domain.notification.service.NotificationService.AllocationReservedNotice;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService.AllocationCandidate;
import com.goingon.reketbackend.global.config.TimeConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class AllocationServiceImplTest {

    private static final Long PRODUCT_ID = 10L;
    private static final Long EVENT_ID = 50L;
    /** 2026-12-22 10:00 KST 고정 */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 22, 10, 0);

    @Mock
    private AllocationMapper allocationMapper;
    @Mock
    private InventoryService inventoryService;
    @Mock
    private QuotaService quotaService;
    @Mock
    private WaitlistService waitlistService;
    @Mock
    private ProductService productService;
    @Mock
    private EventService eventService;
    @Mock
    private NotificationService notificationService;
    @Spy
    private Clock clock = Clock.fixed(NOW.atZone(TimeConfig.ZONE_ID).toInstant(), TimeConfig.ZONE_ID);

    @InjectMocks
    private AllocationServiceImpl allocationService;

    private final AtomicLong allocationIds = new AtomicLong(900);

    @BeforeEach
    void setUp() {
        lenient().when(productService.getEventIdForShare(PRODUCT_ID)).thenReturn(EVENT_ID);
        lenient().when(eventService.getEventDetail(EVENT_ID)).thenReturn(event(NOW.plusDays(3)));
        // INSERT 시 배정 ID 발급
        lenient().when(allocationMapper.insert(any())).thenAnswer(invocation -> {
            StockAllocation allocation = invocation.getArgument(0);
            ReflectionTestUtils.setField(allocation, "allocationId", allocationIds.incrementAndGet());
            return 1;
        });
    }

    private static EventDetailResponse event(LocalDateTime allocationEndAt) {
        return EventDetailResponse.builder()
                .eventId(EVENT_ID)
                .startAt(NOW.minusDays(2))
                .endAt(NOW.minusDays(1))
                .cancelDeadlineAt(NOW.minusDays(1))
                .allocationEndAt(allocationEndAt)
                .build();
    }

    private void givenPending(int pending) {
        given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, pending));
    }

    private void givenCandidates(AllocationCandidate... candidates) {
        given(waitlistService.lockAllocationCandidates(PRODUCT_ID)).willReturn(List.of(candidates));
    }

    private void givenUsersWithReserved(Long... userIds) {
        given(allocationMapper.findUserIdsWithReserved(PRODUCT_ID)).willReturn(List.of(userIds));
    }

    @Test
    @DisplayName("재고 잠금 → 상품 공유 잠금·재배정 마감 확인 → 대기 잠금 → 한도 → 대기 수량 → 배정 생성 → pending→hold 순서로 배정한다")
    void allocateInOrder() {
        givenPending(2);
        givenCandidates(new AllocationCandidate(1L, 101L, 2));
        givenUsersWithReserved();

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        InOrder order = inOrder(inventoryService, productService, waitlistService, quotaService, allocationMapper);
        order.verify(inventoryService).lockByProductId(PRODUCT_ID);
        order.verify(productService).getEventIdForShare(PRODUCT_ID);
        order.verify(waitlistService).lockAllocationCandidates(PRODUCT_ID);
        order.verify(quotaService).moveWaitingToHeld(PRODUCT_ID, 101L, 2);
        order.verify(waitlistService).reduceForAllocation(1L, 2, 2);
        order.verify(allocationMapper).insert(any());
        order.verify(inventoryService).holdPendingStock(PRODUCT_ID, 901L, 2);   // INSERT로 발급된 배정 ID로 이동
        assertThat(result).isEqualTo(new AllocationResult(2, 1, 0, 0));
        verify(inventoryService, never()).releasePendingStock(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("배정은 RESERVED, 배정 시각부터 3시간 확보로 만든다 (POL-ALC-006)")
    void reservesForThreeHours() {
        givenPending(1);
        givenCandidates(new AllocationCandidate(1L, 101L, 1));
        givenUsersWithReserved();

        allocationService.allocate(PRODUCT_ID);

        ArgumentCaptor<StockAllocation> captor = ArgumentCaptor.forClass(StockAllocation.class);
        verify(allocationMapper).insert(captor.capture());
        StockAllocation allocation = captor.getValue();
        assertThat(allocation.getWaitlistId()).isEqualTo(1L);
        assertThat(allocation.getQuantity()).isEqualTo(1);
        assertThat(allocation.getStatus()).isEqualTo(AllocationStatus.RESERVED);
        assertThat(allocation.getAllocatedAt()).isEqualTo(NOW);
        assertThat(allocation.getExpiresAt()).isEqualTo(NOW.plusHours(3));
    }

    @Test
    @DisplayName("배정마다 상품명·수량·확정 기한으로 알림을 저장하고, 상품명은 한 번만 읽는다 (NOTI-001, POL-ALC-007)")
    void notifiesEachAllocation() {
        givenPending(5);
        givenCandidates(new AllocationCandidate(1L, 101L, 3), new AllocationCandidate(2L, 102L, 3));
        givenUsersWithReserved();
        given(allocationMapper.findProductName(PRODUCT_ID)).willReturn("딸기 모찌");

        allocationService.allocate(PRODUCT_ID);

        verify(allocationMapper, times(1)).findProductName(PRODUCT_ID);
        verify(notificationService).createAllocationReserved(
                new AllocationReservedNotice(101L, 901L, "딸기 모찌", 3, NOW.plusHours(3)));
        verify(notificationService).createAllocationReserved(
                new AllocationReservedNotice(102L, 902L, "딸기 모찌", 2, NOW.plusHours(3)));
    }

    @Test
    @DisplayName("배정이 없으면 상품명을 읽지 않고 알림도 만들지 않는다")
    void noNotificationWithoutAllocation() {
        givenPending(2);
        givenCandidates(new AllocationCandidate(1L, 101L, 2));
        givenUsersWithReserved(101L);

        allocationService.allocate(PRODUCT_ID);

        verify(allocationMapper, never()).findProductName(anyLong());
        verifyNoInteractions(notificationService);
    }

    @Test
    @DisplayName("재고가 부족하면 앞 순번부터 가능한 만큼 배정하고 뒤 대기는 부분 배정한다 (POL-ALC-003, 004)")
    void partialAllocationInQueueOrder() {
        givenPending(5);
        givenCandidates(new AllocationCandidate(1L, 101L, 3), new AllocationCandidate(2L, 102L, 3));
        givenUsersWithReserved();

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(waitlistService).reduceForAllocation(1L, 3, 3);
        verify(waitlistService).reduceForAllocation(2L, 3, 2);   // 1개는 같은 순번으로 계속 대기
        verify(quotaService).moveWaitingToHeld(PRODUCT_ID, 102L, 2);
        assertThat(result).isEqualTo(new AllocationResult(5, 2, 0, 0));
    }

    @Test
    @DisplayName("미확정 배정이 있는 사용자는 건너뛰지 않고 그 몫을 보류한다. 후순위는 보류분을 가져가지 못한다 (POL-ALC-009~011)")
    void holdShareOfUserWithReservedAllocation() {
        givenPending(3);
        givenCandidates(new AllocationCandidate(1L, 101L, 2), new AllocationCandidate(2L, 102L, 2));
        givenUsersWithReserved(101L);

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(quotaService, never()).moveWaitingToHeld(eq(PRODUCT_ID), eq(101L), anyInt());
        verify(waitlistService, never()).reduceForAllocation(eq(1L), anyInt(), anyInt());
        verify(waitlistService).reduceForAllocation(2L, 2, 1);   // 3 - 보류 2 = 1개만
        assertThat(result).isEqualTo(new AllocationResult(1, 1, 2, 0));
        verify(inventoryService, never()).releasePendingStock(anyLong(), anyInt(), anyString());
    }

    @Test
    @DisplayName("같은 사용자의 대기가 여러 건이면 이번 실행에서는 첫 대기만 배정하고 뒤쪽 대기 몫은 보류한다")
    void sameUserGetsOnlyOneAllocationPerRun() {
        givenPending(4);
        givenCandidates(new AllocationCandidate(1L, 101L, 2), new AllocationCandidate(2L, 101L, 2));
        givenUsersWithReserved();

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(allocationMapper, times(1)).insert(any());
        verify(waitlistService).reduceForAllocation(1L, 2, 2);
        verify(waitlistService, never()).reduceForAllocation(eq(2L), anyInt(), anyInt());
        assertThat(result).isEqualTo(new AllocationResult(2, 1, 2, 0));
    }

    @Test
    @DisplayName("배정하고 남은 수량을 받을 대기가 없으면 판매 가능 재고로 반환한다 (POL-ALC-020)")
    void releaseLeftoverWhenNoMoreWaiters() {
        givenPending(5);
        givenCandidates(new AllocationCandidate(1L, 101L, 2));
        givenUsersWithReserved();

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(inventoryService).releasePendingStock(eq(PRODUCT_ID), eq(3), startsWith("PENDING_RELEASE:" + PRODUCT_ID + ":"));
        assertThat(result).isEqualTo(new AllocationResult(2, 1, 0, 3));
    }

    @Test
    @DisplayName("대기가 하나도 없으면 보류 재고 전부를 판매 가능 재고로 반환한다")
    void releaseAllWhenNoWaiters() {
        givenPending(4);
        givenCandidates();
        givenUsersWithReserved();

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(inventoryService).releasePendingStock(eq(PRODUCT_ID), eq(4), anyString());
        verifyNoInteractions(quotaService);
        assertThat(result).isEqualTo(AllocationResult.releasedOnly(4));
    }

    @Test
    @DisplayName("보류분만 남고 더 줄 대기가 없으면 반환하지 않는다 (보류분은 pending에 남긴다)")
    void keepHeldShareInPending() {
        givenPending(2);
        givenCandidates(new AllocationCandidate(1L, 101L, 2));
        givenUsersWithReserved(101L);

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(inventoryService, never()).releasePendingStock(anyLong(), anyInt(), anyString());
        assertThat(result).isEqualTo(new AllocationResult(0, 0, 2, 0));
    }

    @Test
    @DisplayName("보류 재고가 없으면 재고 잠금만 하고 끝낸다")
    void nothingToAllocate() {
        givenPending(0);

        assertThat(allocationService.allocate(PRODUCT_ID)).isEqualTo(AllocationResult.nothing());
        verifyNoInteractions(productService, eventService, waitlistService, quotaService, allocationMapper);
    }

    @Test
    @DisplayName("재배정 마감 정각부터는 배정하지 않고 마감 처리한다: 미배정 대기 CLOSED, 보류 재고 전부 반환 (POL-END-006, 008, 009)")
    void closeAfterAllocationDeadline() {
        givenPending(3);
        given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW));

        AllocationResult result = allocationService.allocate(PRODUCT_ID);

        verify(waitlistService).closeRemaining(PRODUCT_ID);
        verify(inventoryService).releasePendingStock(eq(PRODUCT_ID), eq(3), anyString());
        verify(waitlistService, never()).lockAllocationCandidates(anyLong());
        verifyNoInteractions(quotaService, allocationMapper);
        assertThat(result).isEqualTo(AllocationResult.releasedOnly(3));
    }

    @Test
    @DisplayName("재배정 마감 직전에는 배정한다")
    void allocateJustBeforeDeadline() {
        givenPending(1);
        given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW.plusNanos(1_000)));
        givenCandidates(new AllocationCandidate(1L, 101L, 1));
        givenUsersWithReserved();

        assertThat(allocationService.allocate(PRODUCT_ID).allocationCount()).isEqualTo(1);
    }
}
