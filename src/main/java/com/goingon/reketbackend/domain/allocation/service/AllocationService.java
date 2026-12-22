package com.goingon.reketbackend.domain.allocation.service;

public interface AllocationService {

    /**
     * 상품의 보류 재고(pending)를 대기 순번대로 배정한다.
     * 트랜잭션의 첫 SQL이 재고 잠금이어야 하므로, 이벤트 리스너·스케줄러처럼 새 트랜잭션에서 호출한다.
     */
    AllocationResult allocate(Long productId);

    /**
     * @param allocatedQuantity 새로 배정한 수량 합
     * @param allocationCount   새로 만든 배정 건수
     * @param heldQuantity      미확정 배정이 있는 사용자 몫이라 보류해 둔 수량 (pending에 남음)
     * @param releasedQuantity  유효 대기자가 없거나 재배정 마감이 지나 판매 가능 재고로 돌린 수량
     */
    record AllocationResult(int allocatedQuantity, int allocationCount, int heldQuantity, int releasedQuantity) {

        public static AllocationResult nothing() {
            return new AllocationResult(0, 0, 0, 0);
        }

        public static AllocationResult releasedOnly(int releasedQuantity) {
            return new AllocationResult(0, 0, 0, releasedQuantity);
        }
    }
}
