package com.goingon.reketbackend.domain.allocation.service;

import java.time.LocalDateTime;

/**
 * 배정 확정 시 WAITLIST 주문을 만드는 주문 도메인(A) 연동 지점. (5.5.9, 2026-12-22 회의록 3번, PR #44 리뷰)
 * <p>
 * 구현(A)이 할 일:
 * <ul>
 *     <li>orders: order_type = WAITLIST, status = CONFIRMED(결제 도입 전), reserved_at = allocatedAt,
 *         expires_at = expiresAt, confirmed_at = confirmedAt, idempotency_key = {@code ALLOCATION:{allocationId}}(주문 쪽 생성)</li>
 *     <li>order_items: allocation_id = allocationId. UNIQUE라 배정당 주문은 1건이다.</li>
 *     <li>재고 hold → confirmed(ORDER_CONFIRM), 한도 held → confirmed. 조건부 UPDATE로만 바꾸고 일반 조회 값에 의존하지 않는다.</li>
 * </ul>
 * 배정 확정 트랜잭션 안에서 호출된다(MANDATORY). 호출 전에 재고 행과 배정 행이 잠겨 있다.
 * 이후 이 WAITLIST 주문이 취소돼도 대기는 COMPLETED로 두고, 재고(confirmed → pending)·한도 차감·재고 반환 이벤트는 주문 취소가 처리한다.
 * <p>
 * 주문 기능이 생기기 전까지는 {@link UnavailableWaitlistOrderCreator}가 등록되어 확정 요청을 거절한다.
 */
public interface WaitlistOrderCreator {

    /**
     * @return 생성된 주문 ID
     */
    Long createWaitlistOrder(WaitlistOrderCommand command);

    /**
     * @param allocatedAt 배정 시각 → orders.reserved_at
     * @param expiresAt   배정 만료 시각 → orders.expires_at
     * @param confirmedAt 확정 시각(배정 resolved_at과 같은 값) → orders.confirmed_at
     */
    record WaitlistOrderCommand(
            Long userId,
            Long allocationId,
            Long productId,
            int quantity,
            LocalDateTime allocatedAt,
            LocalDateTime expiresAt,
            LocalDateTime confirmedAt
    ) {
    }
}
