package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.entity.Inventory;
import com.goingon.reketbackend.domain.inventory.entity.InventoryEventType;
import com.goingon.reketbackend.domain.inventory.entity.InventoryHistory;
import com.goingon.reketbackend.domain.inventory.entity.InventoryState;
import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.mapper.InventoryHistoryMapper;
import com.goingon.reketbackend.domain.inventory.mapper.InventoryMapper;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.ReleaseReason;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryServiceImplTest {

    private static final Long PRODUCT_ID = 17L;
    private static final Long ALLOCATION_ID = 31L;
    private static final String RELEASE_KEY = "PENDING_RELEASE:17:61d76dac-4b01-467e-8261-a05f098327ef";

    @Mock
    private InventoryMapper inventoryMapper;

    @Mock
    private InventoryHistoryMapper historyMapper;

    @Mock
    private Inventory inventory;

    @InjectMocks
    private InventoryServiceImpl inventoryService;

    @ParameterizedTest
    @ValueSource(ints = {20, 1})
    @DisplayName("초기 재고를 생성하고 전량을 판매 가능 상태로 기록한다")
    void initializeStock(int quantity) {
        // Given
        when(inventoryMapper.insert(PRODUCT_ID, quantity)).thenReturn(1);
        when(historyMapper.insert(any(InventoryHistory.class))).thenReturn(1);

        // When
        inventoryService.initializeStock(PRODUCT_ID, quantity);

        // Then
        verify(inventoryMapper).insert(PRODUCT_ID, quantity);
        assertHistory(null, InventoryState.AVAILABLE, quantity, null,
            InventoryEventType.STOCK_INITIALIZED, "INIT:17");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    @DisplayName("초기 재고 생성 행 수가 한 건이 아니면 이력을 저장하지 않는다")
    void initializeStock_invalidInsertCount(int rows) {
        // Given
        when(inventoryMapper.insert(PRODUCT_ID, 3)).thenReturn(rows);

        // When & Then
        assertThrows(IllegalStateException.class, () -> inventoryService.initializeStock(PRODUCT_ID, 3));
        verifyNoInteractions(historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    @DisplayName("초기 재고 이력 저장 행 수가 한 건이 아니면 실패한다")
    void initializeStock_invalidHistoryCount(int rows) {
        // Given
        when(inventoryMapper.insert(PRODUCT_ID, 3)).thenReturn(1);
        when(historyMapper.insert(any(InventoryHistory.class))).thenReturn(rows);

        // When & Then
        assertThrows(IllegalStateException.class, () -> inventoryService.initializeStock(PRODUCT_ID, 3));
        verify(historyMapper).insert(any(InventoryHistory.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {7, 0})
    @DisplayName("품절인 경우를 포함해 판매 가능한 재고 수량을 반환한다")
    void getAvailableStock(int quantity) {
        // Given
        when(inventoryMapper.findByProductId(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventory.getAvailableStock()).thenReturn(quantity);

        // When
        int result = inventoryService.getAvailableStock(PRODUCT_ID);

        // Then
        assertEquals(quantity, result);
    }

    @Test
    @DisplayName("잠금 조회한 판매 가능 재고와 보류 재고를 스냅샷으로 반환한다")
    void lockByProductId() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventory.getAvailableStock()).thenReturn(7);
        when(inventory.getPendingStock()).thenReturn(2);

        // When
        StockSnapshot snapshot = inventoryService.lockByProductId(PRODUCT_ID);

        // Then
        assertEquals(new StockSnapshot(7, 2), snapshot);
        verify(inventoryMapper).findByProductIdForUpdate(PRODUCT_ID);
    }

    @Test
    @DisplayName("재고를 잠금 조회한 후 순번을 증가시키고 증가 전 순번을 반환한다")
    void issueWaitlistSequence() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventory.getNextWaitlistSequence()).thenReturn(42L);
        when(inventoryMapper.incrementWaitlistSequence(PRODUCT_ID)).thenReturn(1);

        // When
        long sequence = inventoryService.issueWaitlistSequence(PRODUCT_ID);

        // Then
        assertEquals(42L, sequence);
        InOrder order = inOrder(inventoryMapper, inventory);
        order.verify(inventoryMapper).findByProductIdForUpdate(PRODUCT_ID);
        order.verify(inventory).getNextWaitlistSequence();
        order.verify(inventoryMapper).incrementWaitlistSequence(PRODUCT_ID);
        verify(inventoryMapper).incrementWaitlistSequence(PRODUCT_ID);
    }

    @Test
    @DisplayName("판매 가능 재고 조회 시 재고 행이 없으면 재고 미존재 예외가 발생한다")
    void getAvailableStock_notFound() {
        // Given
        when(inventoryMapper.findByProductId(PRODUCT_ID)).thenReturn(Optional.empty());

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.getAvailableStock(PRODUCT_ID));

        // Then
        assertEquals(InventoryErrorCode.INVENTORY_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    @DisplayName("잠금 조회 시 재고 행이 없으면 재고 미존재 예외가 발생한다")
    void lockByProductId_notFound() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.empty());

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.lockByProductId(PRODUCT_ID));

        // Then
        assertEquals(InventoryErrorCode.INVENTORY_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    @DisplayName("순번 발급 시 재고 행이 없으면 재고 미존재 예외가 발생한다")
    void issueWaitlistSequence_notFound() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.empty());

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.issueWaitlistSequence(PRODUCT_ID));

        // Then
        assertEquals(InventoryErrorCode.INVENTORY_NOT_FOUND, exception.getErrorCode());
        verify(inventoryMapper, never()).incrementWaitlistSequence(PRODUCT_ID);
    }

    @Test
    @DisplayName("보류 재고를 임시 확보하고 배정 ID로 확보 이력을 기록한다")
    void holdPendingStock() {
        // Given
        when(inventoryMapper.movePendingToHold(PRODUCT_ID, 3)).thenReturn(1);
        when(historyMapper.insert(any(InventoryHistory.class))).thenReturn(1);

        // When
        inventoryService.holdPendingStock(PRODUCT_ID, ALLOCATION_ID, 3);

        // Then
        verify(inventoryMapper).movePendingToHold(PRODUCT_ID, 3);
        assertHistory(InventoryState.PENDING, InventoryState.HOLD, 3, ALLOCATION_ID,
            InventoryEventType.ALLOCATION_RESERVED, "ALLOC_HOLD:31");
    }

    @ParameterizedTest
    @CsvSource({
        "REJECTED, ALLOCATION_REJECTED",
        "EXPIRED, ALLOCATION_EXPIRED"
    })
    @DisplayName("배정 거절과 만료를 구분해 임시 확보 재고의 보류 반환 이력을 기록한다")
    void returnAllocationToPending(ReleaseReason reason, InventoryEventType eventType) {
        // Given
        when(inventoryMapper.moveHoldToPending(PRODUCT_ID, 3)).thenReturn(1);
        when(historyMapper.insert(any(InventoryHistory.class))).thenReturn(1);

        // When
        inventoryService.returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, 3, reason);

        // Then
        verify(inventoryMapper).moveHoldToPending(PRODUCT_ID, 3);
        assertHistory(InventoryState.HOLD, InventoryState.PENDING, 3, ALLOCATION_ID,
            eventType, "ALLOC_RETURN:31");
    }

    @Test
    @DisplayName("배정 ID가 없으면 보류 재고를 확보하지 않는다")
    void holdPendingStock_nullAllocationId() {
        assertThrows(IllegalArgumentException.class, () -> inventoryService.holdPendingStock(PRODUCT_ID, null, 3));
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @ParameterizedTest
    @CsvSource({", REJECTED", "31, "})
    @DisplayName("배정 ID 또는 사유가 없으면 임시 확보 재고를 반환하지 않는다")
    void returnAllocationToPending_missingArgument(Long allocationId, ReleaseReason reason) {
        assertThrows(IllegalArgumentException.class,
            () -> inventoryService.returnAllocationToPending(PRODUCT_ID, allocationId, 3, reason));
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {55, 150})
    @DisplayName("보류 재고를 판매 가능 상태로 전환하고 최대 150자의 이동 키를 그대로 저장한다")
    void releasePendingStock(int targetLength) {
        // Given
        String key = RELEASE_KEY + "x".repeat(targetLength - RELEASE_KEY.length());
        when(inventoryMapper.movePendingToAvailable(PRODUCT_ID, 3)).thenReturn(1);
        when(historyMapper.insert(any(InventoryHistory.class))).thenReturn(1);

        // When
        inventoryService.releasePendingStock(PRODUCT_ID, 3, key);

        // Then
        verify(inventoryMapper).movePendingToAvailable(PRODUCT_ID, 3);
        assertHistory(InventoryState.PENDING, InventoryState.AVAILABLE, 3, null,
            InventoryEventType.PENDING_RELEASED, key);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    @DisplayName("이동 키가 없거나 공백이면 보류 재고를 해제하지 않는다")
    void releasePendingStock_blankKey(String key) {
        assertThrows(IllegalArgumentException.class, () -> inventoryService.releasePendingStock(PRODUCT_ID, 3, key));
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("이동 키가 151자이면 보류 재고를 해제하지 않는다")
    void releasePendingStock_keyTooLong() {
        String key = "x".repeat(151);

        assertThrows(IllegalArgumentException.class, () -> inventoryService.releasePendingStock(PRODUCT_ID, 3, key));
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("초기 재고 생성 시 수량이 1 미만이면 저장하지 않는다")
    void initializeStock_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.initializeStock(PRODUCT_ID, quantity));

        // Then
        assertEquals(InventoryErrorCode.INVALID_STOCK_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("대기 순번 증가 시 변경된 행이 없으면 순번 발급에 실패한다")
    void issueWaitlistSequence_noRowsUpdated() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.incrementWaitlistSequence(PRODUCT_ID)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.issueWaitlistSequence(PRODUCT_ID));

        // Then
        assertEquals(InventoryErrorCode.WAITLIST_SEQUENCE_UPDATE_FAILED, exception.getErrorCode());
    }

    @Test
    @DisplayName("대기 순번 증가 시 여러 행이 변경되면 순번 발급에 실패한다")
    void issueWaitlistSequence_multipleRowsUpdated() {
        // Given
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventoryMapper.incrementWaitlistSequence(PRODUCT_ID)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class,
            () -> inventoryService.issueWaitlistSequence(PRODUCT_ID));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("보류 재고 확보 시 수량이 1 미만이면 저장하지 않는다")
    void holdPendingStock_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.holdPendingStock(PRODUCT_ID, ALLOCATION_ID, quantity));

        // Then
        assertEquals(InventoryErrorCode.INVALID_STOCK_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("보류 재고 확보 시 변경된 행이 없으면 예외가 발생하고 이력을 남기지 않는다")
    void holdPendingStock_noRowsUpdated() {
        // Given
        when(inventoryMapper.movePendingToHold(PRODUCT_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.holdPendingStock(PRODUCT_ID, ALLOCATION_ID, 3));

        // Then
        assertEquals(InventoryErrorCode.INSUFFICIENT_PENDING_STOCK, exception.getErrorCode());
        verifyNoInteractions(historyMapper);
    }

    @Test
    @DisplayName("보류 재고 확보 시 여러 행이 변경되면 예외가 발생하고 이력을 남기지 않는다")
    void holdPendingStock_multipleRowsUpdated() {
        // Given
        when(inventoryMapper.movePendingToHold(PRODUCT_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class,
            () -> inventoryService.holdPendingStock(PRODUCT_ID, ALLOCATION_ID, 3));
        verifyNoInteractions(historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("배정 재고 반환 시 수량이 1 미만이면 저장하지 않는다")
    void returnAllocationToPending_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, quantity, ReleaseReason.REJECTED));

        // Then
        assertEquals(InventoryErrorCode.INVALID_STOCK_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("배정 재고 반환 시 변경된 행이 없으면 예외가 발생하고 이력을 남기지 않는다")
    void returnAllocationToPending_noRowsUpdated() {
        // Given
        when(inventoryMapper.moveHoldToPending(PRODUCT_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, 3, ReleaseReason.REJECTED));

        // Then
        assertEquals(InventoryErrorCode.INSUFFICIENT_HOLD_STOCK, exception.getErrorCode());
        verifyNoInteractions(historyMapper);
    }

    @Test
    @DisplayName("배정 재고 반환 시 여러 행이 변경되면 예외가 발생하고 이력을 남기지 않는다")
    void returnAllocationToPending_multipleRowsUpdated() {
        // Given
        when(inventoryMapper.moveHoldToPending(PRODUCT_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class,
            () -> inventoryService.returnAllocationToPending(PRODUCT_ID, ALLOCATION_ID, 3, ReleaseReason.REJECTED));
        verifyNoInteractions(historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("보류 재고 해제 시 수량이 1 미만이면 저장하지 않는다")
    void releasePendingStock_invalidQuantity(int quantity) {
        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.releasePendingStock(PRODUCT_ID, quantity, RELEASE_KEY));

        // Then
        assertEquals(InventoryErrorCode.INVALID_STOCK_QUANTITY, exception.getErrorCode());
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("보류 재고 해제 시 변경된 행이 없으면 예외가 발생하고 이력을 남기지 않는다")
    void releasePendingStock_noRowsUpdated() {
        // Given
        when(inventoryMapper.movePendingToAvailable(PRODUCT_ID, 3)).thenReturn(0);

        // When
        BusinessException exception = assertThrows(BusinessException.class,
            () -> inventoryService.releasePendingStock(PRODUCT_ID, 3, RELEASE_KEY));

        // Then
        assertEquals(InventoryErrorCode.INSUFFICIENT_PENDING_STOCK, exception.getErrorCode());
        verifyNoInteractions(historyMapper);
    }

    @Test
    @DisplayName("보류 재고 해제 시 여러 행이 변경되면 예외가 발생하고 이력을 남기지 않는다")
    void releasePendingStock_multipleRowsUpdated() {
        // Given
        when(inventoryMapper.movePendingToAvailable(PRODUCT_ID, 3)).thenReturn(2);

        // When & Then
        assertThrows(IllegalStateException.class,
            () -> inventoryService.releasePendingStock(PRODUCT_ID, 3, RELEASE_KEY));
        verifyNoInteractions(historyMapper);
    }

    @Test
    @DisplayName("커서 이후 보류 재고가 있는 상품 ID를 조회 순서대로 반환한다")
    void findPendingProductIds() {
        // Given
        when(inventoryMapper.findPendingProductIds(10L, 2)).thenReturn(List.of(17L, 23L));

        // When
        List<Long> result = inventoryService.findPendingProductIds(10L, 2);

        // Then
        assertEquals(List.of(17L, 23L), result);
    }

    @Test
    @DisplayName("첫 페이지에 보류 상품이 없으면 빈 목록을 반환한다")
    void findPendingProductIds_empty() {
        when(inventoryMapper.findPendingProductIds(0L, 1)).thenReturn(List.of());

        List<Long> result = inventoryService.findPendingProductIds(0L, 1);

        assertEquals(List.of(), result);
        verify(inventoryMapper).findPendingProductIds(0L, 1);
    }

    @ParameterizedTest
    @CsvSource({"-1, 1", "0, 0", "0, -1"})
    @DisplayName("커서가 음수이거나 조회 개수가 1 미만이면 조회하지 않는다")
    void findPendingProductIds_invalidCondition(long afterProductId, int limit) {
        assertThrows(IllegalArgumentException.class,
            () -> inventoryService.findPendingProductIds(afterProductId, limit));
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("초기 재고 수정 수량이 양수가 아니면 잠금과 이력 저장을 건너뛴다")
    void invalidInitialStockUpdate(int quantity) {
        BusinessException error = assertThrows(BusinessException.class,
            () -> inventoryService.updateInitialStock(PRODUCT_ID, quantity));

        assertEquals(InventoryErrorCode.INVALID_STOCK_QUANTITY, error.getErrorCode());
        verifyNoInteractions(inventoryMapper, historyMapper);
    }

    @Test
    @DisplayName("같은 초기 재고를 요청하면 변경 SQL과 이력 저장을 호출하지 않는다")
    void unchangedInitialStock() {
        when(inventoryMapper.findByProductIdForUpdate(PRODUCT_ID)).thenReturn(Optional.of(inventory));
        when(inventory.getTotalStock()).thenReturn(10);

        inventoryService.updateInitialStock(PRODUCT_ID, 10);

        verify(inventoryMapper, never()).updateInitialStock(PRODUCT_ID, 10);
        verifyNoInteractions(historyMapper);
    }

    private void assertHistory(
        InventoryState from, InventoryState to, int quantity, Long allocationId,
        InventoryEventType eventType, String movementKey
    ) {
        ArgumentCaptor<InventoryHistory> captor = ArgumentCaptor.forClass(InventoryHistory.class);
        verify(historyMapper).insert(captor.capture());
        InventoryHistory history = captor.getValue();
        assertEquals(PRODUCT_ID, history.getProductId());
        assertEquals(allocationId, history.getAllocationId());
        assertEquals(from, history.getFromState());
        assertEquals(to, history.getToState());
        assertEquals(quantity, history.getQuantity());
        assertEquals(eventType, history.getEventType());
        assertEquals(movementKey, history.getMovementKey());
    }
}
