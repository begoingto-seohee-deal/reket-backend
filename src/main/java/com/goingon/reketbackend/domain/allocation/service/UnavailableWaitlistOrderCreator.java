package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.exception.AllocationErrorCode;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.springframework.stereotype.Component;

/**
 * 주문 기능(A) 연동 전 임시 구현. 확정 요청을 501로 거절하고, 트랜잭션은 롤백되어 배정은 RESERVED로 남는다.
 * A의 주문 서비스가 {@link WaitlistOrderCreator}를 구현하면 이 클래스를 삭제한다.
 */
@Component
public class UnavailableWaitlistOrderCreator implements WaitlistOrderCreator {

    @Override
    public Long createWaitlistOrder(Long userId, Long allocationId, Long productId, int quantity) {
        throw new BusinessException(AllocationErrorCode.ALLOCATION_CONFIRM_NOT_AVAILABLE);
    }
}
