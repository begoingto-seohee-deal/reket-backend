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

    record AllocationCandidate(Long waitlistId, Long userId, int remainingQuantity) {
    }
}
