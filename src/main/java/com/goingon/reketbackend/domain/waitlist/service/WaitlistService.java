package com.goingon.reketbackend.domain.waitlist.service;

import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistSearchRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistResponse;
import com.goingon.reketbackend.global.response.PageResponse;

import java.util.List;

public interface WaitlistService {

    WaitlistApplyResult apply(Long userId, WaitlistApplyRequest request, String idempotencyKey);

    PageResponse<WaitlistResponse> getMyWaitlists(Long userId, WaitlistSearchRequest request);

    WaitlistResponse getWaitlist(Long userId, Long waitlistId);

    WaitlistResponse decreaseQuantity(Long userId, Long waitlistId, int newQuantity);

    void cancel(Long userId, Long waitlistId);

    // ---- 배정(allocation) 연동. 배정 트랜잭션 안에서만 호출한다. (MANDATORY) ----

    /**
     * 배정 대상 대기를 순번 순서로 잠가서 반환한다. ACTIVE이고 미배정 수량이 남은 대기만.
     * 호출 전에 같은 상품의 재고 행을 먼저 잠가야 한다. (잠금 순서 예외: inventories → waitlists → quotas)
     */
    List<AllocationCandidate> lockAllocationCandidates(Long productId);

    /**
     * 배정한 만큼 미배정 수량을 줄인다. 순번은 유지한다. (POL-ALC-005)
     * 재고·대기 행 잠금 아래에서 호출하므로 조건이 맞지 않으면 정합성 오류다.
     */
    void reduceForAllocation(Long waitlistId, int expectedRemaining, int quantity);

    /**
     * 미배정 수량이 0이고 미확정(RESERVED) 배정이 더 없으면 대기를 COMPLETED로 바꾼다. 배정 확정 직후 호출한다.
     */
    void completeIfFulfilled(Long waitlistId);

    /**
     * 배정 거절·만료 시 같은 사용자·상품의 진행 중 대기를 모두 CANCELLED로 끝내고 미배정 수량만큼 대기 한도를 돌려준다.
     * (POL-ALC-015) 확정된 구매와 다른 상품의 대기는 건드리지 않는다. (POL-ALC-017, 018)
     *
     * @return 종료한 대기 수
     */
    int cancelRemainingOfUser(Long productId, Long userId);

    /**
     * 재배정 마감 처리: 미배정 수량이 남은 진행 중 대기를 CLOSED로 끝내고 대기 한도를 돌려준다. (POL-END-008)
     * 미배정 수량이 0인 대기(미확정 배정 처리 중)는 그대로 둔다. (POL-END-007)
     *
     * @return 종료한 대기 수
     */
    int closeRemaining(Long productId);

    /**
     * 재배정 마감 시각이 지났는데 미배정 수량이 남은 진행 중 대기가 있는 상품. 마감 스케줄러가 페이지로 순회한다.
     */
    List<Long> findClosableProductIds(long afterProductId, int limit);

    /**
     * 진행 중(ACTIVE) 대기가 있는지. 회원 탈퇴 전 확인용 (탈퇴한 사용자에게 재고가 배정되어 묶이지 않게).
     */
    boolean hasActiveWaitlist(Long userId);

    record AllocationCandidate(Long waitlistId, Long userId, int remainingQuantity) {
    }
}
