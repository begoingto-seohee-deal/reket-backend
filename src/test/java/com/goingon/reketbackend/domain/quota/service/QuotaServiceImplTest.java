package com.goingon.reketbackend.domain.quota.service;

import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.quota.dto.response.ProductQuotaResponse;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.mapper.QuotaMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuotaServiceImplTest {

    private static final Long PRODUCT_ID = 17L;
    private static final Long USER_ID = 31L;

    @Mock
    private QuotaMapper quotaMapper;

    @Mock
    private EventService eventService;

    @InjectMocks
    private QuotaServiceImpl quotaService;

    @Test
    @DisplayName("이벤트 존재를 확인한 뒤 상품별 한도 현황을 조회한다")
    void getMyQuotas() {
        var quotas = List.of(new ProductQuotaResponse(PRODUCT_ID, 5, 1, 1, 1, 2));
        when(quotaMapper.findQuotasByEventId(9L, USER_ID)).thenReturn(quotas);

        assertEquals(quotas, quotaService.getMyQuotas(9L, USER_ID));

        var order = inOrder(eventService, quotaMapper);
        order.verify(eventService).getEventDetail(9L);
        order.verify(quotaMapper).findQuotasByEventId(9L, USER_ID);
    }

    @Test
    @DisplayName("이벤트가 없으면 한도를 조회하지 않고 이벤트 미존재 예외를 전달한다")
    void getMyQuotas_eventNotFound() {
        when(eventService.getEventDetail(9L)).thenThrow(new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        var exception = assertThrows(BusinessException.class, () -> quotaService.getMyQuotas(9L, USER_ID));

        assertEquals(EventErrorCode.EVENT_NOT_FOUND, exception.getErrorCode());
        verifyNoInteractions(quotaMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 0})
    @DisplayName("잔여 구매 한도가 0인 경우에도 조회한 수량을 그대로 반환한다")
    void getRemainingQuantity(int remaining) {
        // Given
        when(quotaMapper.findRemainingQuantity(PRODUCT_ID, USER_ID)).thenReturn(Optional.of(remaining));

        // When
        int result = quotaService.getRemainingQuantity(PRODUCT_ID, USER_ID);

        // Then
        assertEquals(remaining, result);
    }

    @Test
    @DisplayName("잔여 한도 조회 결과가 없으면 상품 미존재 예외가 발생한다")
    void getRemainingQuantity_productNotFound() {
        // Given
        when(quotaMapper.findRemainingQuantity(PRODUCT_ID, USER_ID)).thenReturn(Optional.empty());

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.getRemainingQuantity(PRODUCT_ID, USER_ID));

        // Then
        assertEquals(ProductErrorCode.PRODUCT_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    @DisplayName("한도 행 생성 및 잠금 요청에 상품과 사용자 ID를 전달한다")
    void lockOrCreate() {
        // When
        quotaService.lockOrCreate(PRODUCT_ID, USER_ID);

        // Then
        verify(quotaMapper).insertIfAbsent(PRODUCT_ID, USER_ID);
    }

    @Test
    @DisplayName("대기 수량 증가 요청은 지정한 상품과 사용자의 수량을 한 번 변경한다")
    void addWaiting() {
        // Given
        when(quotaMapper.addWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(1);

        // When
        quotaService.addWaiting(PRODUCT_ID, USER_ID, 3);

        // Then
        verify(quotaMapper).addWaiting(PRODUCT_ID, USER_ID, 3);
        verifyNoMoreInteractions(quotaMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("대기 수량 증가 시 수량이 1 미만이면 변경을 요청하지 않는다")
    void addWaiting_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.addWaiting(PRODUCT_ID, USER_ID, quantity));

        // Then
        assertEquals(QuotaErrorCode.INVALID_QUOTA_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(quotaMapper);
    }

    @Test
    @DisplayName("대기 증가가 0건이고 활성 상품이면 구매 한도 초과로 처리한다")
    void addWaiting_activeProductOverLimit() {
        // Given
        when(quotaMapper.addWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(0);
        when(quotaMapper.findActiveProductId(PRODUCT_ID)).thenReturn(Optional.of(PRODUCT_ID));

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.addWaiting(PRODUCT_ID, USER_ID, 3));

        // Then
        assertEquals(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED, exception.getErrorCode());
        verify(quotaMapper).findActiveProductId(PRODUCT_ID);
    }

    @Test
    @DisplayName("대기 증가가 0건이고 삭제 또는 미존재로 활성 상품이 없으면 상품 미존재로 처리한다")
    void addWaiting_productNotFound() {
        // Given
        when(quotaMapper.addWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(0);
        when(quotaMapper.findActiveProductId(PRODUCT_ID)).thenReturn(Optional.empty());

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.addWaiting(PRODUCT_ID, USER_ID, 3));

        // Then
        assertEquals(ProductErrorCode.PRODUCT_NOT_FOUND, exception.getErrorCode());
        verify(quotaMapper).findActiveProductId(PRODUCT_ID);
    }

    @Test
    @DisplayName("대기 수량 증가 시 여러 행이 변경되면 실패한다")
    void addWaiting_multipleRowsUpdated() {
        // Given
        when(quotaMapper.addWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class, () -> quotaService.addWaiting(PRODUCT_ID, USER_ID, 3));
        verify(quotaMapper).addWaiting(PRODUCT_ID, USER_ID, 3);
        verifyNoMoreInteractions(quotaMapper);
    }

    @Test
    @DisplayName("대기 수량 차감 요청은 지정한 상품과 사용자의 수량을 한 번 변경한다")
    void releaseWaiting() {
        // Given
        when(quotaMapper.releaseWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(1);

        // When
        quotaService.releaseWaiting(PRODUCT_ID, USER_ID, 3);

        // Then
        verify(quotaMapper).releaseWaiting(PRODUCT_ID, USER_ID, 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("대기 수량 차감 시 수량이 1 미만이면 변경을 요청하지 않는다")
    void releaseWaiting_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.releaseWaiting(PRODUCT_ID, USER_ID, quantity));

        // Then
        assertEquals(QuotaErrorCode.INVALID_QUOTA_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(quotaMapper);
    }

    @Test
    @DisplayName("대기 수량 차감 시 변경된 행이 없으면 대기 수량 부족 예외가 발생한다")
    void releaseWaiting_noRowsUpdated() {
        // Given
        when(quotaMapper.releaseWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.releaseWaiting(PRODUCT_ID, USER_ID, 3));

        // Then
        assertEquals(QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY, exception.getErrorCode());
    }

    @Test
    @DisplayName("대기 수량 차감 시 여러 행이 변경되면 실패한다")
    void releaseWaiting_multipleRowsUpdated() {
        // Given
        when(quotaMapper.releaseWaiting(PRODUCT_ID, USER_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class, () -> quotaService.releaseWaiting(PRODUCT_ID, USER_ID, 3));
    }

    @Test
    @DisplayName("대기 수량의 임시 확보 전환 요청은 지정한 상품과 사용자의 수량을 한 번 변경한다")
    void moveWaitingToHeld() {
        // Given
        when(quotaMapper.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(1);

        // When
        quotaService.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3);

        // Then
        verify(quotaMapper).moveWaitingToHeld(PRODUCT_ID, USER_ID, 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("대기 수량의 임시 확보 전환 시 수량이 1 미만이면 변경을 요청하지 않는다")
    void moveWaitingToHeld_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.moveWaitingToHeld(PRODUCT_ID, USER_ID, quantity));

        // Then
        assertEquals(QuotaErrorCode.INVALID_QUOTA_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(quotaMapper);
    }

    @Test
    @DisplayName("대기 수량의 임시 확보 전환 시 변경된 행이 없으면 대기 수량 부족 예외가 발생한다")
    void moveWaitingToHeld_noRowsUpdated() {
        // Given
        when(quotaMapper.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3));

        // Then
        assertEquals(QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY, exception.getErrorCode());
    }

    @Test
    @DisplayName("대기 수량의 임시 확보 전환 시 여러 행이 변경되면 실패한다")
    void moveWaitingToHeld_multipleRowsUpdated() {
        // Given
        when(quotaMapper.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class, () -> quotaService.moveWaitingToHeld(PRODUCT_ID, USER_ID, 3));
    }

    @Test
    @DisplayName("임시 확보 해제 요청은 지정한 상품과 사용자의 수량을 한 번 변경한다")
    void releaseHeld() {
        // Given
        when(quotaMapper.releaseHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(1);

        // When
        quotaService.releaseHeld(PRODUCT_ID, USER_ID, 3);

        // Then
        verify(quotaMapper).releaseHeld(PRODUCT_ID, USER_ID, 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("임시 확보 해제 시 수량이 1 미만이면 변경을 요청하지 않는다")
    void releaseHeld_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.releaseHeld(PRODUCT_ID, USER_ID, quantity));

        // Then
        assertEquals(QuotaErrorCode.INVALID_QUOTA_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(quotaMapper);
    }

    @Test
    @DisplayName("임시 확보 해제 시 변경된 행이 없으면 임시 확보 수량 부족 예외가 발생한다")
    void releaseHeld_noRowsUpdated() {
        // Given
        when(quotaMapper.releaseHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> quotaService.releaseHeld(PRODUCT_ID, USER_ID, 3));

        // Then
        assertEquals(QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY, exception.getErrorCode());
    }

    @Test
    @DisplayName("임시 확보 해제 시 여러 행이 변경되면 실패한다")
    void releaseHeld_multipleRowsUpdated() {
        // Given
        when(quotaMapper.releaseHeld(PRODUCT_ID, USER_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class, () -> quotaService.releaseHeld(PRODUCT_ID, USER_ID, 3));
    }
}
