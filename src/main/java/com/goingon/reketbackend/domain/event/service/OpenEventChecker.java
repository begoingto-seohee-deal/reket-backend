package com.goingon.reketbackend.domain.event.service;

/**
 * 상점에 아직 끝나지 않은 판매 이벤트가 있는지 확인한다. 상점 삭제(store 도메인)에서 사용한다. (#65)
 * <p>
 * EventServiceImpl이 StoreService를 의존하므로, StoreServiceImpl이 EventService를 주입받으면 순환 참조로 앱이 뜨지 않는다.
 * 그래서 StoreService를 의존하지 않는 별도 인터페이스로 분리한다.
 */
public interface OpenEventChecker {

    /**
     * 삭제되지 않은 이벤트 중 재배정 마감 전(now < allocation_end_at)인 이벤트가 있으면 true.
     * 판매가 끝나도 주문 취소·재배정이 마감까지 이어지므로 판매 종료가 아니라 재배정 마감을 기준으로 한다.
     * <p>
     * 잠금 없는 조회다. 호출하는 트랜잭션은 다른 조회보다 먼저 상점 행을 {@code FOR UPDATE}로 잠가야 한다.
     * REPEATABLE READ에서는 첫 일반 SELECT 때 스냅샷이 정해져, 잠금을 기다리는 동안 커밋된 이벤트를 못 볼 수 있다.
     */
    boolean hasOpenEvents(Long storeId);
}
