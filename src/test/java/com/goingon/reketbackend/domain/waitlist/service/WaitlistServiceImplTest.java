package com.goingon.reketbackend.domain.waitlist.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistSearchRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistResponse;
import com.goingon.reketbackend.domain.waitlist.entity.RankedWaitlist;
import com.goingon.reketbackend.domain.waitlist.entity.Waitlist;
import com.goingon.reketbackend.domain.waitlist.entity.WaitlistStatus;
import com.goingon.reketbackend.domain.waitlist.exception.WaitlistErrorCode;
import com.goingon.reketbackend.domain.waitlist.mapper.WaitlistMapper;
import com.goingon.reketbackend.global.config.TimeConfig;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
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
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class WaitlistServiceImplTest {

    private static final Long USER_ID = 1L;
    private static final Long OTHER_USER_ID = 2L;
    private static final Long PRODUCT_ID = 10L;
    private static final Long WAITLIST_ID = 100L;
    private static final String KEY = "key-1";

    @Mock
    private WaitlistMapper waitlistMapper;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private QuotaService quotaService;

    @Mock
    private ProductService productService;

    @Mock
    private EventService eventService;

    /** 2026-12-22 10:00 KST 고정 */
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 22, 10, 0);
    private static final Long EVENT_ID = 50L;

    @Spy
    private Clock clock = Clock.fixed(NOW.atZone(TimeConfig.ZONE_ID).toInstant(), TimeConfig.ZONE_ID);

    @InjectMocks
    private WaitlistServiceImpl waitlistService;

    private static Waitlist waitlist(Long userId, int requested, int remaining, WaitlistStatus status) {
        Waitlist waitlist = Waitlist.create(userId, PRODUCT_ID, 5L, requested, KEY);
        ReflectionTestUtils.setField(waitlist, "waitlistId", WAITLIST_ID);
        ReflectionTestUtils.setField(waitlist, "remainingQuantity", remaining);
        ReflectionTestUtils.setField(waitlist, "status", status);
        return waitlist;
    }

    private static EventDetailResponse event(LocalDateTime startAt, LocalDateTime endAt) {
        return EventDetailResponse.builder()
                .eventId(EVENT_ID)
                .startAt(startAt)
                .endAt(endAt)
                .allocationEndAt(endAt.plusDays(5))
                .cancelDeadlineAt(endAt)
                .build();
    }

    private static void assertErrorCode(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(expected);
    }

    @Nested
    @DisplayName("대기 신청")
    class Apply {

        private final WaitlistApplyRequest request = new WaitlistApplyRequest(PRODUCT_ID, 3);

        /** 기본: 판매 중인 이벤트. 멱등 재요청처럼 기간 검증 전에 끝나는 테스트도 있어 lenient */
        @BeforeEach
        void onSale() {
            lenient().when(productService.getEventIdForShare(PRODUCT_ID)).thenReturn(EVENT_ID);
            lenient().when(eventService.getEventDetail(EVENT_ID)).thenReturn(event(NOW.minusDays(1), NOW.plusDays(9)));
        }

        private void givenStockShortAndNoReplay() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
        }

        private void assertNothingChanged() {
            verifyNoInteractions(quotaService);
            verify(inventoryService, never()).issueWaitlistSequence(anyLong());
            verify(waitlistMapper, never()).insert(any());
        }

        @Test
        @DisplayName("판매 시작 전이면 SALE_NOT_STARTED이고 한도·순번을 건드리지 않는다")
        void saleNotStarted() {
            givenStockShortAndNoReplay();
            given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW.plusSeconds(1), NOW.plusDays(9)));

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY), WaitlistErrorCode.SALE_NOT_STARTED);
            assertNothingChanged();
        }

        @Test
        @DisplayName("판매 시작 시각 정각부터 신청할 수 있다")
        void saleStartsAtStartAt() {
            givenStockShortAndNoReplay();
            given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW, NOW.plusDays(9)));
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(1L);
            given(waitlistMapper.findById(any())).willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));

            assertThat(waitlistService.apply(USER_ID, request, KEY).created()).isTrue();
        }

        @Test
        @DisplayName("판매 종료 시각 정각부터는 SALE_ENDED이고 한도·순번을 건드리지 않는다 (POL-END-002)")
        void saleEndedAtEndAt() {
            givenStockShortAndNoReplay();
            given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW.minusDays(9), NOW));

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY), WaitlistErrorCode.SALE_ENDED);
            assertNothingChanged();
        }

        @Test
        @DisplayName("판매 종료 직전에는 신청할 수 있다")
        void saleOpenJustBeforeEnd() {
            givenStockShortAndNoReplay();
            given(eventService.getEventDetail(EVENT_ID)).willReturn(event(NOW.minusDays(9), NOW.plusNanos(1_000)));
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(1L);
            given(waitlistMapper.findById(any())).willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));

            assertThat(waitlistService.apply(USER_ID, request, KEY).created()).isTrue();
        }

        @Test
        @DisplayName("판매가 끝난 뒤에도 같은 키 재요청은 기존 대기를 그대로 재응답한다 (기간 검증 전에 멱등 확인)")
        void replayAfterSaleEnded() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY))
                    .willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));

            WaitlistApplyResult result = waitlistService.apply(USER_ID, request, KEY);

            assertThat(result.created()).isFalse();
            verifyNoInteractions(productService, eventService, quotaService);
        }

        @Test
        @DisplayName("삭제된 상품이면 상품 공유 잠금 조회의 PRODUCT_NOT_FOUND를 그대로 던진다")
        void deletedProduct() {
            givenStockShortAndNoReplay();
            given(productService.getEventIdForShare(PRODUCT_ID))
                    .willThrow(new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY), ProductErrorCode.PRODUCT_NOT_FOUND);
            assertNothingChanged();
        }

        @Test
        @DisplayName("재고 잠금 → 멱등 확인 → 상품 공유 잠금·판매 기간 검증 → 한도 잠금 → 대기 수량 증가 → 순번 발급 → 저장 순서로 처리한다")
        void applyInAgreedOrder() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(7L);
            given(waitlistMapper.insert(any())).willAnswer(invocation -> {
                Waitlist inserted = invocation.getArgument(0);
                ReflectionTestUtils.setField(inserted, "waitlistId", WAITLIST_ID);
                given(waitlistMapper.findById(WAITLIST_ID)).willReturn(Optional.of(inserted));
                return 1;
            });

            WaitlistApplyResult result = waitlistService.apply(USER_ID, request, KEY);

            InOrder order = inOrder(inventoryService, waitlistMapper, productService, quotaService);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(waitlistMapper).findByUserIdAndIdempotencyKey(USER_ID, KEY);
            order.verify(productService).getEventIdForShare(PRODUCT_ID);
            order.verify(quotaService).lockOrCreate(PRODUCT_ID, USER_ID);
            order.verify(quotaService).addWaiting(PRODUCT_ID, USER_ID, 3);
            order.verify(inventoryService).issueWaitlistSequence(PRODUCT_ID);
            order.verify(waitlistMapper).insert(any());

            assertThat(result.created()).isTrue();
            WaitlistResponse response = result.waitlist();
            assertThat(response.queueSequence()).isEqualTo(7L);
            assertThat(response.requestedQuantity()).isEqualTo(3);
            assertThat(response.remainingQuantity()).isEqualTo(3);
            assertThat(response.status()).isEqualTo(WaitlistStatus.ACTIVE);
        }

        @Test
        @DisplayName("구매 가능 재고가 신청 수량 이상이면 거절하고 한도·순번을 건드리지 않는다")
        void rejectWhenStockAvailable() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(3, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY),
                    WaitlistErrorCode.STOCK_AVAILABLE_FOR_PURCHASE);

            verifyNoInteractions(quotaService);
            verify(inventoryService, never()).issueWaitlistSequence(anyLong());
            verify(waitlistMapper, never()).insert(any());
        }

        @Test
        @DisplayName("구매 가능 재고가 신청 수량보다 적으면(부분 부족) 신청할 수 있다")
        void allowWhenStockPartiallyShort() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(2, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(1L);
            given(waitlistMapper.findById(any())).willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));

            assertThat(waitlistService.apply(USER_ID, request, KEY).created()).isTrue();
            verify(quotaService).addWaiting(PRODUCT_ID, USER_ID, 3);
        }

        @Test
        @DisplayName("한도 초과 예외는 그대로 전달하고 순번 발급·저장을 하지 않는다")
        void quotaExceeded() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
            willThrow(new BusinessException(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED))
                    .given(quotaService).addWaiting(PRODUCT_ID, USER_ID, 3);

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY),
                    QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED);

            verify(inventoryService, never()).issueWaitlistSequence(anyLong());
            verify(waitlistMapper, never()).insert(any());
        }

        @Test
        @DisplayName("같은 멱등 키·같은 내용의 재요청은 기존 신청을 돌려주고 한도·순번을 다시 바꾸지 않는다")
        void replaySameRequest() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY))
                    .willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));

            WaitlistApplyResult result = waitlistService.apply(USER_ID, request, KEY);

            assertThat(result.created()).isFalse();
            assertThat(result.waitlist().waitlistId()).isEqualTo(WAITLIST_ID);
            verifyNoInteractions(quotaService);
            verify(inventoryService, never()).issueWaitlistSequence(anyLong());
            verify(waitlistMapper, never()).insert(any());
        }

        @Test
        @DisplayName("같은 멱등 키인데 내용이 다르면 IDEMPOTENCY_KEY_CONFLICT")
        void replayDifferentRequest() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY))
                    .willReturn(Optional.of(waitlist(USER_ID, 1, 1, WaitlistStatus.ACTIVE)));

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY),
                    WaitlistErrorCode.IDEMPOTENCY_KEY_CONFLICT);
            verifyNoInteractions(quotaService);
        }

        @Test
        @DisplayName("저장 시 멱등 키 UNIQUE 위반(다른 상품 동시 요청)이면 IDEMPOTENCY_KEY_CONFLICT로 바꿔 롤백되게 한다")
        void duplicateKeyOnInsert() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(1L);
            given(waitlistMapper.insert(any())).willThrow(new DuplicateKeyException(
                    "Duplicate entry '1-key-1' for key 'waitlists.uk_waitlists_idempotency'"));

            assertErrorCode(() -> waitlistService.apply(USER_ID, request, KEY),
                    WaitlistErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }

        @Test
        @DisplayName("저장 시 순번 UNIQUE 위반이면 멱등 키 충돌로 숨기지 않고 정합성 오류(IllegalStateException)로 던진다")
        void duplicateSequenceOnInsert() {
            given(inventoryService.lockByProductId(PRODUCT_ID)).willReturn(new StockSnapshot(0, 0));
            given(waitlistMapper.findByUserIdAndIdempotencyKey(USER_ID, KEY)).willReturn(Optional.empty());
            given(inventoryService.issueWaitlistSequence(PRODUCT_ID)).willReturn(7L);
            DuplicateKeyException cause = new DuplicateKeyException(
                    "Duplicate entry '10-7' for key 'waitlists.uk_waitlists_sequence'");
            given(waitlistMapper.insert(any())).willThrow(cause);

            assertThatThrownBy(() -> waitlistService.apply(USER_ID, request, KEY))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("productId=10")
                    .hasMessageContaining("queueSequence=7")
                    .hasCause(cause);
        }
    }

    @Nested
    @DisplayName("수량 감소")
    class Decrease {

        @Test
        @DisplayName("재고 잠금 → 대기 행 잠금 재조회 → 줄인 만큼 한도 복구 → 조건부 수량 변경 순서로 처리하고 순번은 유지한다")
        void decrease() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 5, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 5, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.updateRemainingQuantity(WAITLIST_ID, 5, 2)).willReturn(1);

            WaitlistResponse response = waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 2);

            InOrder order = inOrder(inventoryService, quotaService, waitlistMapper);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(waitlistMapper).findByIdForUpdate(WAITLIST_ID);
            order.verify(quotaService).releaseWaiting(PRODUCT_ID, USER_ID, 3);
            order.verify(waitlistMapper).updateRemainingQuantity(WAITLIST_ID, 5, 2);
            assertThat(response.remainingQuantity()).isEqualTo(2);
            assertThat(response.requestedQuantity()).isEqualTo(5);
            assertThat(response.queueSequence()).isEqualTo(5L);
        }

        @Test
        @DisplayName("변경 수량이 현재 미배정 수량 이상이면 INVALID_DECREASE_QUANTITY이고 잠그지 않는다")
        void notDecreasing() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 3, WaitlistStatus.ACTIVE)));

            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 3),
                    WaitlistErrorCode.INVALID_DECREASE_QUANTITY);
            verifyNoInteractions(inventoryService, quotaService);
        }

        @Test
        @DisplayName("조건부 수량 변경이 0건이면 WAITLIST_CONCURRENTLY_MODIFIED (한도 복구까지 롤백)")
        void concurrentlyModified() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 5, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 5, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.updateRemainingQuantity(WAITLIST_ID, 5, 2)).willReturn(0);

            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 2),
                    WaitlistErrorCode.WAITLIST_CONCURRENTLY_MODIFIED);
        }

        @Test
        @DisplayName("잠금을 기다리는 동안 미배정 수량이 줄었으면 최신 값 기준으로 INVALID_DECREASE_QUANTITY이고 한도를 건드리지 않는다")
        void remainingChangedWhileWaiting() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 5, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 2, WaitlistStatus.ACTIVE)));

            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 2),
                    WaitlistErrorCode.INVALID_DECREASE_QUANTITY);
            verifyNoInteractions(quotaService);
            verify(waitlistMapper, never()).updateRemainingQuantity(anyLong(), anyInt(), anyInt());
        }

        @Test
        @DisplayName("남의 대기면 WAITLIST_ACCESS_DENIED")
        void notOwner() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(OTHER_USER_ID, 5, 5, WaitlistStatus.ACTIVE)));

            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 2),
                    WaitlistErrorCode.WAITLIST_ACCESS_DENIED);
            verifyNoInteractions(inventoryService, quotaService);
        }

        @Test
        @DisplayName("진행 중이 아니면 WAITLIST_NOT_ACTIVE, 미배정 수량이 없으면 NO_REMAINING_QUANTITY")
        void notChangeable() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 0, WaitlistStatus.CANCELLED)));
            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 1),
                    WaitlistErrorCode.WAITLIST_NOT_ACTIVE);

            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 0, WaitlistStatus.ACTIVE)));
            assertErrorCode(() -> waitlistService.decreaseQuantity(USER_ID, WAITLIST_ID, 1),
                    WaitlistErrorCode.NO_REMAINING_QUANTITY);

            verifyNoInteractions(inventoryService, quotaService);
        }
    }

    @Nested
    @DisplayName("취소")
    class Cancel {

        @Test
        @DisplayName("재고 잠금 → 대기 행 잠금 재조회 → 미배정 수량만큼 한도 복구 → 조건부 취소 순서로 처리한다")
        void cancel() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 4, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 4, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.cancel(WAITLIST_ID, 4)).willReturn(1);

            waitlistService.cancel(USER_ID, WAITLIST_ID);

            InOrder order = inOrder(inventoryService, quotaService, waitlistMapper);
            order.verify(inventoryService).lockByProductId(PRODUCT_ID);
            order.verify(waitlistMapper).findByIdForUpdate(WAITLIST_ID);
            order.verify(quotaService).releaseWaiting(PRODUCT_ID, USER_ID, 4);
            order.verify(waitlistMapper).cancel(WAITLIST_ID, 4);
        }

        @Test
        @DisplayName("조건부 취소가 0건이면 WAITLIST_CONCURRENTLY_MODIFIED")
        void concurrentlyModified() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 4, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 4, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.cancel(WAITLIST_ID, 4)).willReturn(0);

            assertErrorCode(() -> waitlistService.cancel(USER_ID, WAITLIST_ID),
                    WaitlistErrorCode.WAITLIST_CONCURRENTLY_MODIFIED);
        }

        @Test
        @DisplayName("잠금을 기다리는 동안 이미 취소됐으면 WAITLIST_NOT_ACTIVE이고 한도를 다시 복구하지 않는다")
        void alreadyCancelledWhileWaiting() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 4, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.findByIdForUpdate(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 5, 0, WaitlistStatus.CANCELLED)));

            assertErrorCode(() -> waitlistService.cancel(USER_ID, WAITLIST_ID),
                    WaitlistErrorCode.WAITLIST_NOT_ACTIVE);
            verifyNoInteractions(quotaService);
            verify(waitlistMapper, never()).cancel(anyLong(), anyInt());
        }

        @Test
        @DisplayName("없는 대기면 WAITLIST_NOT_FOUND이고 아무것도 바꾸지 않는다")
        void notFound() {
            given(waitlistMapper.findById(WAITLIST_ID)).willReturn(Optional.empty());

            assertErrorCode(() -> waitlistService.cancel(USER_ID, WAITLIST_ID),
                    WaitlistErrorCode.WAITLIST_NOT_FOUND);
            verifyNoInteractions(inventoryService, quotaService);
            verify(waitlistMapper, never()).cancel(anyLong(), anyInt());
        }
    }

    @Nested
    @DisplayName("내 대기 목록")
    class MyWaitlists {

        @Test
        @DisplayName("목록 쿼리가 계산한 현재 순번을 항목마다 그대로 응답에 담는다")
        void mapsCurrentRankFromQuery() throws Exception {
            var constructor = RankedWaitlist.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            RankedWaitlist ranked = constructor.newInstance();
            ReflectionTestUtils.setField(ranked, "waitlistId", WAITLIST_ID);
            ReflectionTestUtils.setField(ranked, "status", WaitlistStatus.ACTIVE);
            ReflectionTestUtils.setField(ranked, "currentRank", 4L);
            WaitlistSearchRequest request = new WaitlistSearchRequest(null, null, null);
            given(waitlistMapper.findAllByUserId(USER_ID, null, 0, 20)).willReturn(List.of(ranked));
            given(waitlistMapper.countByUserId(USER_ID, null)).willReturn(1L);

            var page = waitlistService.getMyWaitlists(USER_ID, request);

            assertThat(page.content()).singleElement()
                    .satisfies(item -> assertThat(item.currentRank()).isEqualTo(4L));
            verify(waitlistMapper, never()).countAhead(anyLong(), anyLong());   // 항목마다 따로 세지 않는다
        }
    }

    @Nested
    @DisplayName("배정 거절·만료 후 정리, 재배정 마감 (#41)")
    class TerminateForAllocation {

        private Waitlist withRemaining(Long waitlistId, int remaining) {
            Waitlist waitlist = waitlist(USER_ID, 5, remaining, WaitlistStatus.ACTIVE);
            ReflectionTestUtils.setField(waitlist, "waitlistId", waitlistId);
            return waitlist;
        }

        @Test
        @DisplayName("같은 사용자·상품의 진행 중 대기를 모두 CANCELLED로 끝내고, 미배정 수량이 있는 것만 대기 한도를 돌려준다 (POL-ALC-015)")
        void cancelRemainingOfUser() {
            given(waitlistMapper.findActiveByUserAndProductForUpdate(PRODUCT_ID, USER_ID))
                    .willReturn(List.of(withRemaining(1L, 0), withRemaining(2L, 3)));
            given(waitlistMapper.terminate(anyLong(), any(), anyInt())).willReturn(1);

            assertThat(waitlistService.cancelRemainingOfUser(PRODUCT_ID, USER_ID)).isEqualTo(2);

            verify(quotaService).releaseWaiting(PRODUCT_ID, USER_ID, 3);
            verify(quotaService, never()).releaseWaiting(PRODUCT_ID, USER_ID, 0);
            verify(waitlistMapper).terminate(1L, WaitlistStatus.CANCELLED, 0);
            verify(waitlistMapper).terminate(2L, WaitlistStatus.CANCELLED, 3);
        }

        @Test
        @DisplayName("재배정 마감: 미배정 수량이 남은 대기를 CLOSED로 끝내고 대기 한도를 돌려준다 (POL-END-008)")
        void closeRemaining() {
            given(waitlistMapper.findAllocationCandidatesForUpdate(PRODUCT_ID))
                    .willReturn(List.of(withRemaining(3L, 2)));
            given(waitlistMapper.terminate(3L, WaitlistStatus.CLOSED, 2)).willReturn(1);

            assertThat(waitlistService.closeRemaining(PRODUCT_ID)).isEqualTo(1);

            InOrder order = inOrder(quotaService, waitlistMapper);
            order.verify(quotaService).releaseWaiting(PRODUCT_ID, USER_ID, 2);
            order.verify(waitlistMapper).terminate(3L, WaitlistStatus.CLOSED, 2);
        }

        @Test
        @DisplayName("잠근 뒤 종료가 0건이면 정합성 오류")
        void terminateMissIsIntegrityError() {
            given(waitlistMapper.findAllocationCandidatesForUpdate(PRODUCT_ID))
                    .willReturn(List.of(withRemaining(3L, 2)));
            given(waitlistMapper.terminate(3L, WaitlistStatus.CLOSED, 2)).willReturn(0);

            assertThatThrownBy(() -> waitlistService.closeRemaining(PRODUCT_ID))
                    .isInstanceOf(IllegalStateException.class);
        }
    }

    @Nested
    @DisplayName("상세 조회")
    class Detail {

        @Test
        @DisplayName("진행 중이면 앞선 대기 수 + 1을 현재 순번으로 돌려준다")
        void currentRank() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 3, 3, WaitlistStatus.ACTIVE)));
            given(waitlistMapper.countAhead(PRODUCT_ID, 5L)).willReturn(2L);

            assertThat(waitlistService.getWaitlist(USER_ID, WAITLIST_ID).currentRank()).isEqualTo(3L);
        }

        @Test
        @DisplayName("취소된 대기는 현재 순번이 null")
        void noRankWhenCancelled() {
            given(waitlistMapper.findById(WAITLIST_ID))
                    .willReturn(Optional.of(waitlist(USER_ID, 3, 0, WaitlistStatus.CANCELLED)));

            assertThat(waitlistService.getWaitlist(USER_ID, WAITLIST_ID).currentRank()).isNull();
            verify(waitlistMapper, never()).countAhead(anyLong(), anyLong());
        }
    }
}
