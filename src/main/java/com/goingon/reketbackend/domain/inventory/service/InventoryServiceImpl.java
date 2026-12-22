package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.entity.Inventory;
import com.goingon.reketbackend.domain.inventory.entity.InventoryEventType;
import com.goingon.reketbackend.domain.inventory.entity.InventoryHistory;
import com.goingon.reketbackend.domain.inventory.entity.InventoryState;
import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.mapper.InventoryHistoryMapper;
import com.goingon.reketbackend.domain.inventory.mapper.InventoryMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class InventoryServiceImpl implements InventoryService {
    private final InventoryMapper inventoryMapper;
    private final InventoryHistoryMapper inventoryHistoryMapper;

    // 상품 등록 시 초기 재고 생성
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void initializeStock(Long productId, int initialStock) {

        // 1. 초기 재고 수량 검증
        validateQuantity(initialStock);

        // 2. 초기 재고 생성
        int insertedRows = inventoryMapper.insert(
            productId,
            initialStock
        );

        // 3. 재고 생성 결과 검증
        if (insertedRows != 1) {
            throw new IllegalStateException(
                "초기 재고 생성에 실패했습니다."
            );
        }

        // 4. 초기 재고 생성 이력 저장
        saveHistory(
            InventoryHistory.builder()
                .productId(productId)
                .fromState(null)
                .toState(InventoryState.AVAILABLE)
                .quantity(initialStock)
                .eventType(InventoryEventType.STOCK_INITIALIZED)
                .movementKey("INIT:" + productId)
                .build()
        );
    }

    // 상품별 구매 가능 재고 조회
    @Override
    @Transactional(readOnly = true)
    public int getAvailableStock(Long productId) {

        Inventory inventory = inventoryMapper
            .findByProductId(productId)
            .orElseThrow(() ->
                new BusinessException(
                    InventoryErrorCode.INVENTORY_NOT_FOUND
                )
            );

        return inventory.getAvailableStock();
    }



    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public StockSnapshot lockByProductId(Long productId) {
        return findAndLockByProductId(productId)
            .orElseThrow(() ->
                new BusinessException(
                    InventoryErrorCode.INVENTORY_NOT_FOUND
                )
            );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<StockSnapshot> findAndLockByProductId(
        Long productId
    ) {
        return inventoryMapper.findByProductIdForUpdate(productId)
            .map(inventory -> new StockSnapshot(
                inventory.getAvailableStock(),
                inventory.getPendingStock()
            ));
    }


    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long issueWaitlistSequence(Long productId){

        //1. 해당 상품의 재고 행 잠금
        Inventory inventory = inventoryMapper
            .findByProductIdForUpdate(productId)
            .orElseThrow(()->
                new BusinessException(
                    InventoryErrorCode.INVENTORY_NOT_FOUND
                )
            );

        //2. 현재 발급할 순번 저장

        long sequence = inventory.getNextWaitlistSequence();

        //3. 다음 신청자를 위해 순번 증가
        int updateRows =
            inventoryMapper.incrementWaitlistSequence(productId);

        //4. 정상적으로 한 행이 변경됐는지 확인
        validateUpdatedRows(
            updateRows,
            InventoryErrorCode.WAITLIST_SEQUENCE_UPDATE_FAILED
        );

        return sequence;

    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdPendingStock(
        Long productId,
        Long allocationId,
        int quantity
    ) {
        // 1. 입력값 검증
        validateQuantity(quantity);
        if (allocationId == null) {
            throw new IllegalArgumentException("배정 ID는 필수입니다.");
        }

        // 2. 보류 재고 → 임시 확보 재고
        int updatedRows = inventoryMapper.movePendingToHold(
            productId,
            quantity
        );

        // 3. 재고 부족 또는 변경 실패 검증
        validateUpdatedRows(
            updatedRows,
            InventoryErrorCode.INSUFFICIENT_PENDING_STOCK
        );

        // 4. 재고 이동 이력 생성
        InventoryHistory history = InventoryHistory.builder()
            .productId(productId)
            .allocationId(allocationId)
            .fromState(InventoryState.PENDING)
            .toState(InventoryState.HOLD)
            .quantity(quantity)
            .eventType(InventoryEventType.ALLOCATION_RESERVED)
            .movementKey("ALLOC_HOLD:" + allocationId)
            .build();

        // 5. 이력 저장
        saveHistory(history);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnAllocationToPending(
        Long productId,
        Long allocationId,
        int quantity,
        ReleaseReason reason
    ) {
        // 1. 입력값 검증
        validateQuantity(quantity);
        if (allocationId == null) {
            throw new IllegalArgumentException("배정 ID는 필수입니다.");
        }
        if (reason == null) {
            throw new IllegalArgumentException("반환 사유는 필수입니다.");
        }

        // 2. 임시 확보 재고 → 보류 재고
        int updatedRows = inventoryMapper.moveHoldToPending(
            productId,
            quantity
        );

        validateUpdatedRows(
            updatedRows,
            InventoryErrorCode.INSUFFICIENT_HOLD_STOCK
        );

        // 3. 반환 사유에 따른 이벤트 유형 결정
        InventoryEventType eventType = switch (reason) {
            case REJECTED -> InventoryEventType.ALLOCATION_REJECTED;
            case EXPIRED -> InventoryEventType.ALLOCATION_EXPIRED;
        };

        // 4. 재고 이동 이력 저장
        saveHistory(
            InventoryHistory.builder()
                .productId(productId)
                .allocationId(allocationId)
                .fromState(InventoryState.HOLD)
                .toState(InventoryState.PENDING)
                .quantity(quantity)
                .eventType(eventType)
                .movementKey("ALLOC_RETURN:" + allocationId)
                .build()
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releasePendingStock(
        Long productId,
        int quantity,
        String movementKey
    ) {
        // 1. 입력값 검증
        validateQuantity(quantity);

        if (movementKey == null
            || movementKey.isBlank()
            || movementKey.length() > 150) {
            throw new IllegalArgumentException(
                "유효하지 않은 재고 이동 키입니다."
            );
        }

        // 2. 보류 재고 → 판매 가능 재고
        int updatedRows = inventoryMapper.movePendingToAvailable(
            productId,
            quantity
        );

        validateUpdatedRows(
            updatedRows,
            InventoryErrorCode.INSUFFICIENT_PENDING_STOCK
        );

        // 3. 재고 이동 이력 저장
        saveHistory(
            InventoryHistory.builder()
                .productId(productId)
                .fromState(InventoryState.PENDING)
                .toState(InventoryState.AVAILABLE)
                .quantity(quantity)
                .eventType(InventoryEventType.PENDING_RELEASED)
                .movementKey(movementKey)
                .build()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findPendingProductIds(
        long afterProductId,
        int limit
    ) {
        if (afterProductId < 0 || limit <= 0) {
            throw new IllegalArgumentException(
                "조회 조건이 올바르지 않습니다."
            );
        }

        return inventoryMapper.findPendingProductIds(
            afterProductId,
            limit
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reserveForOrder(Long productId, Long orderId, Long orderItemId, int quantity) {
        validateQuantity(quantity);
        validateOrderIds(orderId, orderItemId);

        // 판매 가능 재고만 사용한다. 보류(pending) 재고는 기존 대기자 몫이라 신규 구매가 선점하지 않는다.
        validateUpdatedRows(
            inventoryMapper.moveAvailableToHold(productId, quantity),
            InventoryErrorCode.INSUFFICIENT_STOCK
        );

        saveHistory(orderHistory(productId, orderId, quantity,
            InventoryState.AVAILABLE, InventoryState.HOLD,
            InventoryEventType.ORDER_RESERVED, "ORDER_HOLD:" + orderItemId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void confirmOrderHold(Long productId, Long orderId, Long orderItemId, int quantity) {
        validateQuantity(quantity);
        validateOrderIds(orderId, orderItemId);

        validateUpdatedRows(
            inventoryMapper.moveHoldToConfirmed(productId, quantity),
            InventoryErrorCode.INSUFFICIENT_HOLD_STOCK
        );

        saveHistory(orderHistory(productId, orderId, quantity,
            InventoryState.HOLD, InventoryState.CONFIRMED,
            InventoryEventType.ORDER_CONFIRMED, "ORDER_CONFIRM:" + orderItemId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnOrderToPending(
        Long productId,
        Long orderId,
        Long orderItemId,
        int quantity,
        OrderReturnReason reason
    ) {
        validateQuantity(quantity);
        validateOrderIds(orderId, orderItemId);
        if (reason == null) {
            throw new IllegalArgumentException("반환 사유는 필수입니다.");
        }

        boolean confirmed = reason == OrderReturnReason.CANCELLED_CONFIRMED;
        int updatedRows = confirmed
            ? inventoryMapper.moveConfirmedToPending(productId, quantity)
            : inventoryMapper.moveHoldToPending(productId, quantity);
        validateUpdatedRows(
            updatedRows,
            confirmed ? InventoryErrorCode.INSUFFICIENT_CONFIRMED_STOCK : InventoryErrorCode.INSUFFICIENT_HOLD_STOCK
        );

        boolean expired = reason == OrderReturnReason.EXPIRED;
        saveHistory(orderHistory(productId, orderId, quantity,
            confirmed ? InventoryState.CONFIRMED : InventoryState.HOLD, InventoryState.PENDING,
            expired ? InventoryEventType.ORDER_EXPIRED : InventoryEventType.ORDER_CANCELLED,
            (expired ? "ORDER_EXPIRE:" : "ORDER_CANCEL:") + orderItemId));
    }

    private void validateOrderIds(Long orderId, Long orderItemId) {
        if (orderId == null || orderItemId == null) {
            throw new IllegalArgumentException("주문 ID와 주문 상품 ID는 필수입니다.");
        }
    }

    private InventoryHistory orderHistory(
        Long productId,
        Long orderId,
        int quantity,
        InventoryState from,
        InventoryState to,
        InventoryEventType eventType,
        String movementKey
    ) {
        return InventoryHistory.builder()
            .productId(productId)
            .orderId(orderId)
            .fromState(from)
            .toState(to)
            .quantity(quantity)
            .eventType(eventType)
            .movementKey(movementKey)
            .build();
    }

    // 재고 이동 수량 검증
    private void validateQuantity(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(
                InventoryErrorCode.INVALID_STOCK_QUANTITY
            );
        }
    }

    private void saveHistory(InventoryHistory history) {
        try {
            int insertedRows = inventoryHistoryMapper.insert(history);

            if (insertedRows != 1) {
                throw new IllegalStateException(
                    "재고 이동 이력 저장 행 수가 올바르지 않습니다. "
                        + "insertedRows=" + insertedRows
                );
            }
        } catch (DuplicateKeyException e) {
            throw new BusinessException(
                InventoryErrorCode.DUPLICATE_STOCK_MOVEMENT
            );
        }
    }

    // 재고 변경 행 수 검증
    private void validateUpdatedRows(
        int updatedRows,
        InventoryErrorCode errorCode
    ) {
        if (updatedRows == 0) {
            throw new BusinessException(errorCode);
        }

        if (updatedRows != 1) {
            throw new IllegalStateException(
                "재고 변경 행 수가 올바르지 않습니다. "
                    + "updatedRows=" + updatedRows
            );
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void updateInitialStock(Long productId, int initialStock) {

        // 1. 변경 요청 수량 검증
        validateQuantity(initialStock);

        // 2. 기존 재고 조회 및 배타적 잠금
        Inventory inventory = inventoryMapper
            .findByProductIdForUpdate(productId)
            .orElseThrow(() ->
                new BusinessException(
                    InventoryErrorCode.INVENTORY_NOT_FOUND
                )
            );

        // 3. 기존 재고와 변경 요청 수량의 차이 계산
        int difference = initialStock - inventory.getTotalStock();

        // 4. 변경 사항이 없는 경우 종료
        if (difference == 0) {
            return;
        }

        // 5. 초기 재고 수정
        int updatedRows = inventoryMapper.updateInitialStock(
            productId,
            initialStock
        );

        // 6. 재고 변경 결과 검증
        if (updatedRows != 1) {
            throw new BusinessException(
                InventoryErrorCode.INVENTORY_UPDATE_FAILED
            );
        }

        // 7. 재고 증감 여부 확인
        boolean increased = difference > 0;

        // 8. 재고 변경 이력 저장
        saveHistory(
            InventoryHistory.builder()
                .productId(productId)
                .fromState(increased ? null : InventoryState.AVAILABLE)
                .toState(increased ? InventoryState.AVAILABLE : null)
                .quantity(Math.abs(difference))
                .eventType(increased
                    ? InventoryEventType.INITIAL_STOCK_INCREASED
                    : InventoryEventType.INITIAL_STOCK_DECREASED)
                .movementKey("INIT_UPDATE:" + productId + ":" + UUID.randomUUID())
                .build()
        );
    }
}
