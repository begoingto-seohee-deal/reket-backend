package com.goingon.reketbackend.domain.allocation.service;

/**
 * 배정 확정 시 WAITLIST 주문을 만드는 주문 도메인(A) 연동 지점. (5.5.9, 2026-12-22 회의록 3번)
 * <p>
 * 구현(A)이 할 일: orders(WAITLIST, 우선 CONFIRMED로 생성) + order_items(allocation_id) 생성,
 * 재고 hold → confirmed(ORDER_CONFIRM), 한도 held → confirmed.
 * 배정 확정 트랜잭션 안에서 호출된다(MANDATORY). 호출 전에 재고 행과 배정 행이 잠겨 있다.
 * <p>
 * 주문 기능이 생기기 전까지는 {@link UnavailableWaitlistOrderCreator}가 등록되어 확정 요청을 거절한다.
 */
public interface WaitlistOrderCreator {

    /**
     * @return 생성된 주문 ID
     */
    Long createWaitlistOrder(Long userId, Long allocationId, Long productId, int quantity);
}
