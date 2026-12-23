package com.goingon.reketbackend.domain.event.service;

import java.time.Duration;

/**
 * 상점에 아직 끝나지 않은 판매 이벤트가 있는지 확인한다. 상점 삭제(store 도메인)에서 사용한다. (#65)
 * <p>
 * EventServiceImpl이 StoreService를 의존하므로, StoreServiceImpl이 EventService를 주입받으면 순환 참조로 앱이 뜨지 않는다.
 * 그래서 StoreService를 의존하지 않는 별도 인터페이스로 분리한다.
 */
public interface OpenEventChecker {

    /**
     * 재배정 마감 뒤에도 이벤트를 "끝나지 않은" 것으로 보는 여유 시간 = 배정 확정 시간 3시간 + 만료 정리 여유 10분. (#85 리뷰)
     * <ul>
     *     <li>3시간: 마감 직전에 생긴 배정도 마감 뒤 3시간까지 확정할 수 있다(POL-END-007, StockAllocation.HOLD_DURATION).
     *         그동안 상점이 삭제되면 확정은 PRODUCT_NOT_FOUND, 거절 후 재배정은 EVENT_NOT_FOUND가 된다.</li>
     *     <li>10분: 3시간이 되는 순간이 아니라 1분 주기 배정 만료 스케줄러가 만료·재고 정리를 하므로 그 여유.</li>
     * </ul>
     * StockAllocation.HOLD_DURATION보다 길어야 한다(store 테스트에서 확인).
     */
    Duration ALLOCATION_GRACE = Duration.ofHours(3).plusMinutes(10);

    /**
     * 삭제되지 않은 이벤트 중 {@code now < allocation_end_at + ALLOCATION_GRACE}인 이벤트가 있으면 true.
     * 판매가 끝나도 주문 취소·재배정이 마감까지, 마감 직전 배정의 확정이 그 뒤 3시간까지 이어지기 때문이다.
     * <p>
     * 잠금 없는 조회다. 호출하는 트랜잭션은 다른 조회보다 먼저 상점 행을 {@code FOR UPDATE}로 잠가야 한다.
     * REPEATABLE READ에서는 첫 일반 SELECT 때 스냅샷이 정해져, 잠금을 기다리는 동안 커밋된 이벤트를 못 볼 수 있다.
     */
    boolean hasOpenEvents(Long storeId);
}
