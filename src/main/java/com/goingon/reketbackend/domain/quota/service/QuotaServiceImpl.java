package com.goingon.reketbackend.domain.quota.service;

import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.quota.dto.response.ProductQuotaResponse;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.quota.mapper.QuotaMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class QuotaServiceImpl implements QuotaService {
    private final QuotaMapper quotaMapper;
    private final EventService eventService;

    // 사용자별 잔여 구매 가능 수량 조회
    @Override
    @Transactional(readOnly = true)
    public int getRemainingQuantity(Long productId, Long userId) {
        return quotaMapper
            .findRemainingQuantity(productId, userId)
            .orElseThrow(() ->
                new BusinessException(
                    ProductErrorCode.PRODUCT_NOT_FOUND
                )
            );
    }

    // 조회 전용이라 한도 행을 만들거나 잠그지 않는다. 없는·삭제된 이벤트는 EventService가 404로 처리한다.
    @Override
    @Transactional(readOnly = true)
    public List<ProductQuotaResponse> getMyQuotas(Long eventId, Long userId) {
        eventService.getEventDetail(eventId);
        return quotaMapper.findQuotasByEventId(eventId, userId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOrCreate(Long productId, Long userId) {
        quotaMapper.insertIfAbsent(productId, userId);

    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addWaiting(Long productId, Long userId, int quantity) {

        // 1. 요청 수량 검증
        validateQuantity(quantity);

        // 2. 구매 한도 검증 및 대기 수량 증가
        int updatedRows = quotaMapper.addWaiting(
            productId,
            userId,
            quantity
        );

        // 3. 변경 실패 시 상품 존재 및 삭제 여부 확인
        if (updatedRows == 0) {
            quotaMapper.findActiveProductId(productId)
                .orElseThrow(() ->
                    new BusinessException(
                        ProductErrorCode.PRODUCT_NOT_FOUND
                    )
                );
        }

        // 4. 구매 한도 초과 및 변경 행 수 검증
        validateUpdatedRows(
            updatedRows,
            QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED
        );

    }


    // 대기 수량 차감
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseWaiting(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);

        int updatedRows = quotaMapper.releaseWaiting(
            productId,
            userId,
            quantity
        );

        validateUpdatedRows(
            updatedRows,
            QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void moveWaitingToHeld(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);

        int updatedRows = quotaMapper.moveWaitingToHeld(
            productId,
            userId,
            quantity
        );

        validateUpdatedRows(
            updatedRows,
            QuotaErrorCode.INSUFFICIENT_WAITING_QUANTITY
        );
    }

    // 임시 확보 수량 해제
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseHeld(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);

        int updatedRows = quotaMapper.releaseHeld(
            productId,
            userId,
            quantity
        );

        validateUpdatedRows(
            updatedRows,
            QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int lockAndGetRemaining(Long productId, Long userId) {
        quotaMapper.insertIfAbsent(productId, userId);
        return quotaMapper.findRemainingQuantityForUpdate(productId, userId)
            .orElseThrow(() -> new BusinessException(ProductErrorCode.PRODUCT_NOT_FOUND));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addHeld(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);
        validateUpdatedRows(
            quotaMapper.addHeld(productId, userId, quantity),
            QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void moveHeldToConfirmed(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);
        validateUpdatedRows(
            quotaMapper.moveHeldToConfirmed(productId, userId, quantity),
            QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY
        );
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseConfirmed(Long productId, Long userId, int quantity) {
        validateQuantity(quantity);
        validateUpdatedRows(
            quotaMapper.releaseConfirmed(productId, userId, quantity),
            QuotaErrorCode.INSUFFICIENT_CONFIRMED_QUANTITY
        );
    }

    // 한도 변경 수량 검증
    private void validateQuantity(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(
                QuotaErrorCode.INVALID_QUOTA_QUANTITY
            );
        }
    }


    private void validateUpdatedRows(
        int updatedRows,
        QuotaErrorCode errorCode
    ) {
        if (updatedRows == 0) {
            throw new BusinessException(errorCode);
        }

        if (updatedRows != 1) {
            throw new IllegalStateException(
                "사용자별 상품 한도 변경 행 수가 올바르지 않습니다. "
                    + "updatedRows=" + updatedRows
            );
        }
    }
}
