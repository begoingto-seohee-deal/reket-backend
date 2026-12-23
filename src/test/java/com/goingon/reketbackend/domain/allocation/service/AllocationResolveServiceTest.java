package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.entity.AllocationDetail;
import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;
import com.goingon.reketbackend.domain.allocation.exception.AllocationErrorCode;
import com.goingon.reketbackend.domain.allocation.mapper.AllocationMapper;
import com.goingon.reketbackend.domain.allocation.service.WaitlistOrderCreator.WaitlistOrderCommand;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.ReleaseReason;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.config.TimeConfig;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 배정 확정·거절·만료 (5.5.9~5.5.11, #39), 거절·만료 후 정리와 재배정 마감 (5.5.12, 5.5.13, 5.5.17, #41)
 */
@ExtendWith(MockitoExtension.class)
class AllocationResolveServiceTest {

    private static final Long ALLOCATION_ID = 900L;
    private static final Long WAITLIST_ID = 70L;
    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long PRODUCT_ID = 10L;
    private static final Long ORDER_ID = 5000L;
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
    private WaitlistOrderCreator waitlistOrderCreator;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Spy
    private Clock clock = Clock.fixed(NOW.atZone(TimeConfig.ZONE_ID).toInstant(), TimeConfig.ZONE_ID);

    @InjectMocks
    private AllocationServiceImpl allocationService;

    private static AllocationDetail allocation(Long userId, AllocationStatus status, LocalDateTime expiresAt) {
        AllocationDetail detail = newDetail();
        ReflectionTestUtils.setField(detail, "allocationId", ALLOCATION_ID);
        ReflectionTestUtils.setField(detail, "waitlistId", WAITLIST_ID);
        ReflectionTestUtils.setField(detail, "userId", userId);
        ReflectionTestUtils.setField(detail, "productId", PRODUCT_ID);
        ReflectionTestUtils.setField(detail, "quantity", 2);
        ReflectionTestUtils.setField(detail, "status", status);
        ReflectionTestUtils.setField(detail, "allocatedAt", expiresAt.minusHours(3));
        ReflectionTestUtils.setField(detail, "expiresAt", expiresAt);
        return detail;
    }

    private static AllocationDetail newDetail() {
        try {
            var constructor = AllocationDetail.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * reserved()의 배정으로 확정할 때 주문 쪽에 넘기는 값: 배정 시각·만료 시각, 확정 시각 = 배정 resolved_at과 같은 now
     */
    private static WaitlistOrderCommand expectedCommand() {
        return new WaitlistOrderCommand(USER_ID, ALLOCATION_ID, PRODUCT_ID, 2,
                NOW.plusHours(1).minusHours(3), NOW.plusHours(1), NOW);
    }

    private static AllocationDetail reserved() {
        return allocation(USER_ID, AllocationStatus.RESERVED, NOW.plusHours(1));
    }

    private void givenFound(AllocationDetail detail) {
        given(allocationMapper.findDetailById(ALLOCATION_ID)).willReturn(Optional.of(detail));
    }

    private void givenLocked(AllocationDetail detail) {
        given(allocationMapper.findDetailByIdForUpdate(ALLOCATION_ID)).willReturn(Optional.of(detail));
    }

    private static void assertErrorCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(expected);
    }

    @Nested
    @DisplayName("구매 확정")
    class Confirm {

        @Test
        @DisplayName("재고 잠금 → 배정 행 재확인 → 주문 생성 → CONFIRMED → 대기 완료 처리 순서로 확정한다")
        void confirmInOrder() {
            givenFound(reserved());
            givenLocked(reserved());
            given(waitlistOrderCreator.createWaitlistOrder(expectedCommand())).willReturn(ORDER_ID);
            given(allocationMapper.resolve(ALLOCATION_ID, AllocationStatus.CONFIRMED, NOW)).willReturn(1);

            var response = allocationService.confirm(USER_ID, ALLOCATION_ID);

            InOrder order = inOrder(inventoryService, allocationMapper, waitlistOrderCreator, waitlistService);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(allocationMapper).findDetailByIdForUpdate(ALLOCATION_ID);
            order.verify(waitlistOrderCreator).createWaitlistOrder(expectedCommand());
            order.verify(allocationMapper).resolve(ALLOCATION_ID, AllocationStatus.CONFIRMED, NOW);
            order.verify(waitlistService).completeIfFulfilled(WAITLIST_ID);
            assertThat(response.orderId()).isEqualTo(ORDER_ID);
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("남의 배정이면 ALLOCATION_ACCESS_DENIED이고 잠그지 않는다")
        void notOwner() {
            givenFound(allocation(OTHER_USER_ID, AllocationStatus.RESERVED, NOW.plusHours(1)));

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_ACCESS_DENIED);
            verifyNoInteractions(inventoryService, waitlistOrderCreator);
        }

        @Test
        @DisplayName("없는 배정이면 ALLOCATION_NOT_FOUND")
        void notFound() {
            given(allocationMapper.findDetailById(ALLOCATION_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_NOT_FOUND);
        }

        @Test
        @DisplayName("이미 처리된 배정이면 ALLOCATION_NOT_RESERVED이고 잠그지 않는다")
        void alreadyResolved() {
            givenFound(allocation(USER_ID, AllocationStatus.REJECTED, NOW.plusHours(1)));

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_NOT_RESERVED);
            verifyNoInteractions(inventoryService, waitlistOrderCreator);
        }

        @Test
        @DisplayName("만료 시각 정각이면 ALLOCATION_EXPIRED (now < expires_at일 때만 확정)")
        void expiredAtExactTime() {
            givenFound(allocation(USER_ID, AllocationStatus.RESERVED, NOW));

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_EXPIRED);
            verifyNoInteractions(waitlistOrderCreator);
        }

        @Test
        @DisplayName("잠금을 기다리는 동안 다른 요청이 처리했으면 최신 상태 기준으로 ALLOCATION_NOT_RESERVED, 주문을 만들지 않는다")
        void resolvedWhileWaitingForLock() {
            givenFound(reserved());
            givenLocked(allocation(USER_ID, AllocationStatus.EXPIRED, NOW.plusHours(1)));

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_NOT_RESERVED);
            verifyNoInteractions(waitlistOrderCreator);
            verify(allocationMapper, never()).resolve(anyLong(), any(), any());
        }

        @Test
        @DisplayName("주문 생성이 실패하면(예: 상점이 삭제돼 상품 조회 404) 배정을 확정하지 않는다 (트랜잭션 롤백으로 RESERVED 유지)")
        void orderCreationFails() {
            givenFound(reserved());
            givenLocked(reserved());
            given(waitlistOrderCreator.createWaitlistOrder(expectedCommand()))
                    .willThrow(new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));

            assertErrorCode(() -> allocationService.confirm(USER_ID, ALLOCATION_ID),
                    ProductErrorCode.PRODUCT_NOT_FOUND);
            verify(allocationMapper, never()).resolve(anyLong(), any(), any());
            verifyNoInteractions(waitlistService);
        }

        @Test
        @DisplayName("배정 행을 잠근 뒤 상태 변경이 0건이면 정합성 오류로 본다")
        void resolveMissIsIntegrityError() {
            givenFound(reserved());
            givenLocked(reserved());
            given(waitlistOrderCreator.createWaitlistOrder(expectedCommand())).willReturn(ORDER_ID);
            given(allocationMapper.resolve(ALLOCATION_ID, AllocationStatus.CONFIRMED, NOW)).willReturn(0);

            assertThatThrownBy(() -> allocationService.confirm(USER_ID, ALLOCATION_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("allocationId=900");
        }
    }

    @Nested
    @DisplayName("거절")
    class Reject {

        @Test
        @DisplayName("재고 잠금 → 배정 행 재확인 → 정합성 검사 → hold→pending → 한도 held 반환 → REJECTED → 남은 대기 취소 → 재고 반환 이벤트")
        void rejectInOrder() {
            givenFound(reserved());
            givenLocked(reserved());
            given(allocationMapper.resolve(ALLOCATION_ID, AllocationStatus.REJECTED, NOW)).willReturn(1);

            allocationService.reject(USER_ID, ALLOCATION_ID);

            InOrder order = inOrder(inventoryService, allocationMapper, quotaService, waitlistService, eventPublisher);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(allocationMapper).findDetailByIdForUpdate(ALLOCATION_ID);
            order.verify(allocationMapper).findOtherReservedIdsForUpdate(PRODUCT_ID, USER_ID, ALLOCATION_ID);
            order.verify(inventoryService).returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, 2, ReleaseReason.REJECTED);
            order.verify(quotaService).releaseHeld(PRODUCT_ID, USER_ID, 2);
            order.verify(allocationMapper).resolve(ALLOCATION_ID, AllocationStatus.REJECTED, NOW);
            order.verify(waitlistService).cancelRemainingOfUser(PRODUCT_ID, USER_ID);
            order.verify(eventPublisher).publishEvent(new StockReturnedEvent(PRODUCT_ID));
            verifyNoInteractions(waitlistOrderCreator);
        }

        @Test
        @DisplayName("같은 사용자·상품에 다른 RESERVED 배정이 있으면 정합성 오류로 보고 아무것도 바꾸지 않는다 (POL-ALC-016)")
        void otherReservedIsIntegrityError() {
            givenFound(reserved());
            givenLocked(reserved());
            given(allocationMapper.findOtherReservedIdsForUpdate(PRODUCT_ID, USER_ID, ALLOCATION_ID))
                    .willReturn(List.of(901L));

            assertThatThrownBy(() -> allocationService.reject(USER_ID, ALLOCATION_ID))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("others=[901]");
            verify(inventoryService, never()).returnAllocationToPending(anyLong(), anyLong(), anyInt(), any());
            verifyNoInteractions(quotaService, waitlistService, eventPublisher);
        }

        @Test
        @DisplayName("만료 시각이 지났으면 ALLOCATION_EXPIRED (만료는 스케줄러가 처리)")
        void expired() {
            givenFound(allocation(USER_ID, AllocationStatus.RESERVED, NOW.minusSeconds(1)));

            assertErrorCode(() -> allocationService.reject(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_EXPIRED);
            verifyNoInteractions(inventoryService, quotaService, eventPublisher);
        }

        @Test
        @DisplayName("남의 배정이면 ALLOCATION_ACCESS_DENIED")
        void notOwner() {
            givenFound(allocation(OTHER_USER_ID, AllocationStatus.RESERVED, NOW.plusHours(1)));

            assertErrorCode(() -> allocationService.reject(USER_ID, ALLOCATION_ID),
                    AllocationErrorCode.ALLOCATION_ACCESS_DENIED);
        }
    }

    @Nested
    @DisplayName("만료 (스케줄러)")
    class Expire {

        @Test
        @DisplayName("만료 시각이 지난 RESERVED 배정을 EXPIRED로 바꾸고 재고·한도를 돌려준 뒤 재고 반환 이벤트를 발행한다")
        void expire() {
            AllocationDetail expired = allocation(USER_ID, AllocationStatus.RESERVED, NOW);
            givenFound(expired);
            givenLocked(expired);
            given(allocationMapper.resolve(ALLOCATION_ID, AllocationStatus.EXPIRED, NOW)).willReturn(1);

            assertThat(allocationService.expire(ALLOCATION_ID)).isTrue();

            verify(inventoryService).returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, 2, ReleaseReason.EXPIRED);
            verify(quotaService).releaseHeld(PRODUCT_ID, USER_ID, 2);
            verify(waitlistService).cancelRemainingOfUser(PRODUCT_ID, USER_ID);   // POL-ALC-015
            verify(eventPublisher).publishEvent(new StockReturnedEvent(PRODUCT_ID));
        }

        @Test
        @DisplayName("이미 처리됐거나 없는 배정은 잠그지 않고 false")
        void alreadyResolvedOrMissing() {
            given(allocationMapper.findDetailById(ALLOCATION_ID))
                    .willReturn(Optional.of(allocation(USER_ID, AllocationStatus.CONFIRMED, NOW)))
                    .willReturn(Optional.empty());

            assertThat(allocationService.expire(ALLOCATION_ID)).isFalse();
            assertThat(allocationService.expire(ALLOCATION_ID)).isFalse();
            verifyNoInteractions(inventoryService, quotaService, eventPublisher);
        }

        @Test
        @DisplayName("잠금을 기다리는 동안 확정됐으면 만료하지 않고 false (확정·만료 중 하나만 성공)")
        void confirmedWhileWaitingForLock() {
            givenFound(allocation(USER_ID, AllocationStatus.RESERVED, NOW));
            givenLocked(allocation(USER_ID, AllocationStatus.CONFIRMED, NOW));

            assertThat(allocationService.expire(ALLOCATION_ID)).isFalse();
            verify(inventoryService, never()).returnAllocationToPending(anyLong(), anyLong(), anyInt(), any());
            verifyNoInteractions(quotaService, eventPublisher);
        }

        @Test
        @DisplayName("아직 만료 시각 전이면 false")
        void notYetExpired() {
            AllocationDetail notYet = allocation(USER_ID, AllocationStatus.RESERVED, NOW.plusSeconds(1));
            givenFound(notYet);
            givenLocked(notYet);

            assertThat(allocationService.expire(ALLOCATION_ID)).isFalse();
            verifyNoInteractions(quotaService, eventPublisher);
        }
    }

    @Nested
    @DisplayName("재배정 마감 처리")
    class Close {

        private static final Long EVENT_ID = 50L;

        private void givenAllocationEndAt(LocalDateTime allocationEndAt) {
            given(productService.getEventIdForShare(PRODUCT_ID)).willReturn(EVENT_ID);
            given(eventService.getEventDetail(EVENT_ID)).willReturn(EventDetailResponse.builder()
                    .eventId(EVENT_ID).allocationEndAt(allocationEndAt).build());
        }

        @Test
        @DisplayName("마감 정각부터 미배정 대기를 CLOSED로 끝내고 보류 재고를 판매 가능 재고로 돌린다 (POL-END-008, 009)")
        void closeAfterDeadline() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 3));
            givenAllocationEndAt(NOW);

            assertThat(allocationService.close(PRODUCT_ID)).isTrue();

            InOrder order = inOrder(inventoryService, waitlistService);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(waitlistService).closeRemaining(PRODUCT_ID);
            order.verify(inventoryService).releasePendingStock(eq(PRODUCT_ID), eq(3), startsWith("PENDING_RELEASE:"));
            verifyNoInteractions(allocationMapper);   // RESERVED 배정은 건드리지 않는다 (POL-END-007)
        }

        @Test
        @DisplayName("보류 재고가 없으면 대기만 닫는다")
        void closeWithoutPending() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            givenAllocationEndAt(NOW.minusMinutes(1));

            assertThat(allocationService.close(PRODUCT_ID)).isTrue();

            verify(waitlistService).closeRemaining(PRODUCT_ID);
            verify(inventoryService, never()).releasePendingStock(anyLong(), anyInt(), any());
        }

        @Test
        @DisplayName("마감 전이면 아무것도 하지 않고 false")
        void notYetClosed() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 3));
            givenAllocationEndAt(NOW.plusSeconds(1));

            assertThat(allocationService.close(PRODUCT_ID)).isFalse();
            verifyNoInteractions(waitlistService);
            verify(inventoryService, never()).releasePendingStock(anyLong(), anyInt(), any());
        }
    }
}
