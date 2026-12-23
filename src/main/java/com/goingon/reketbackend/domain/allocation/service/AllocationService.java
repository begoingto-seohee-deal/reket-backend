package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.dto.request.AllocationSearchRequest;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationConfirmResponse;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationResponse;
import com.goingon.reketbackend.global.response.PageResponse;

import java.util.List;

public interface AllocationService {

    PageResponse<AllocationResponse> getMyAllocations(Long userId, AllocationSearchRequest request);

    AllocationResponse getAllocation(Long userId, Long allocationId);

    /**
     * 배정 상품 구매 확정. 만료 시각 전(now < expires_at)에만 가능하다. (POL-ALC-008)
     */
    AllocationConfirmResponse confirm(Long userId, Long allocationId);

    /**
     * 배정 거절. 재고는 보류 상태로 돌아가 커밋 후 다음 대기자에게 재배정된다. (POL-ALC-013, 019)
     */
    AllocationResponse reject(Long userId, Long allocationId);

    /**
     * 만료 스케줄러용. 만료 시각이 지난 RESERVED 배정을 만료한다.
     * 이미 처리됐거나(확정·거절·만료) 아직 만료 전이면 아무것도 하지 않고 false. (POL-ALC-014)
     */
    boolean expire(Long allocationId);

    /**
     * 재배정 마감 처리 (POL-END-006~009). 마감 시각이 지났으면 미배정 대기를 CLOSED로 끝내고 보류 재고를 판매 가능 재고로 돌린다.
     * 기존 RESERVED 배정은 각자 만료 시각까지 유지한다. 아직 마감 전이면 아무것도 하지 않고 false.
     */
    boolean close(Long productId);

    /**
     * 마감 처리 대상 상품 ID (마감 스케줄러가 afterProductId부터 페이지로 순회)
     */
    List<Long> findClosableProductIds(long afterProductId, int limit);

    /**
     * 만료 대상 배정 ID (만료 스케줄러가 afterAllocationId부터 페이지로 순회)
     */
    List<Long> findExpiredAllocationIds(long afterAllocationId, int limit);

    /**
     * 미확정(RESERVED) 배정이 있는지. 회원 탈퇴 전 확인용 (먼저 확정하거나 거절해야 한다).
     */
    boolean hasReservedAllocation(Long userId);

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
