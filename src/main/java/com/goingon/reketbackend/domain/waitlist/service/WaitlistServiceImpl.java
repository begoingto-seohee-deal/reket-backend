package com.goingon.reketbackend.domain.waitlist.service;

import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistSearchRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistResponse;
import com.goingon.reketbackend.domain.waitlist.entity.Waitlist;
import com.goingon.reketbackend.domain.waitlist.entity.WaitlistStatus;
import com.goingon.reketbackend.domain.waitlist.exception.WaitlistErrorCode;
import com.goingon.reketbackend.domain.waitlist.mapper.WaitlistMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 품절 상품 대기열.
 * 재고·한도·대기를 바꾸는 작업은 해당 상품의 재고 행을 가장 먼저 잠근다. (transaction-policy.md 락 순서)
 * 재고·한도 변경 메서드(A)는 MANDATORY라 이 클래스의 트랜잭션 안에서 실행된다.
 */
@Service
@RequiredArgsConstructor
public class WaitlistServiceImpl implements WaitlistService {

    private static final String IDEMPOTENCY_UNIQUE_KEY = "uk_waitlists_idempotency";

    private final WaitlistMapper waitlistMapper;
    private final InventoryService inventoryService;
    private final QuotaService quotaService;
    private final ProductService productService;
    private final EventService eventService;
    private final Clock clock;

    /**
     * 대기 신청. 호출 순서는 2026-12-18 A/B 합의를 따른다.
     * 한도 초과는 quotaService.addWaiting이 PURCHASE_LIMIT_EXCEEDED(409)로 던진다.
     */
    @Override
    @Transactional
    public WaitlistApplyResult apply(Long userId, WaitlistApplyRequest request, String idempotencyKey) {
        Long productId = request.productId();
        int quantity = request.quantity();

        // 1. 상품 재고 행 잠금 (상품 단위 직렬화)
        StockSnapshot stock = inventoryService.lockByProductId(productId);

        // 2. 멱등성 확인. 잠금 이후 첫 조회여야 같은 상품의 동시 재요청이 커밋한 결과를 볼 수 있다.
        Optional<Waitlist> existing = waitlistMapper.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), productId, quantity);
        }

        // 3. 판매 기간 검증. 멱등 재요청은 위에서 기간과 무관하게 재응답한다. (종료 직전 신청의 재시도 보호)
        //    상품 공유 잠금(inventories → products)으로 삭제와 경쟁하지 않고, 삭제된 상품이면 PRODUCT_NOT_FOUND
        validateSalePeriod(productService.getEventIdForShare(productId));

        // 4. 대기 신청 가능 여부: 구매 가능 재고로 신청 수량을 채울 수 없을 때만 (POL-WAIT-001)
        if (stock.availableStock() >= quantity) {
            throw new BusinessException(WaitlistErrorCode.STOCK_AVAILABLE_FOR_PURCHASE);
        }

        // 5. 한도 검증 및 대기 수량 증가
        quotaService.lockOrCreate(productId, userId);
        quotaService.addWaiting(productId, userId, quantity);

        // 6. 순번 발급 후 저장
        long queueSequence = inventoryService.issueWaitlistSequence(productId);
        Waitlist waitlist = Waitlist.create(userId, productId, queueSequence, quantity, idempotencyKey);
        try {
            waitlistMapper.insert(waitlist);
        } catch (DuplicateKeyException e) {
            throw translateDuplicateKey(e, productId, queueSequence);
        }

        // 자기 트랜잭션의 INSERT는 조회된다. created_at 등 DB 기본값을 응답에 담는다.
        return new WaitlistApplyResult(WaitlistResponse.from(findWaitlist(waitlist.getWaitlistId())), true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<AllocationCandidate> lockAllocationCandidates(Long productId) {
        return waitlistMapper.findAllocationCandidatesForUpdate(productId).stream()
                .map(waitlist -> new AllocationCandidate(
                        waitlist.getWaitlistId(), waitlist.getUserId(), waitlist.getRemainingQuantity()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reduceForAllocation(Long waitlistId, int expectedRemaining, int quantity) {
        if (quantity <= 0 || quantity > expectedRemaining) {
            throw new IllegalArgumentException(
                    "배정 수량이 올바르지 않습니다. waitlistId=%d, remaining=%d, quantity=%d"
                            .formatted(waitlistId, expectedRemaining, quantity));
        }
        if (waitlistMapper.updateRemainingQuantity(waitlistId, expectedRemaining, expectedRemaining - quantity) == 0) {
            throw new IllegalStateException(
                    "잠금 아래에서 대기 미배정 수량이 달라졌습니다. waitlistId=%d, expected=%d"
                            .formatted(waitlistId, expectedRemaining));
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int cancelRemainingOfUser(Long productId, Long userId) {
        return terminateAll(waitlistMapper.findActiveByUserAndProductForUpdate(productId, userId),
                WaitlistStatus.CANCELLED);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int closeRemaining(Long productId) {
        // 미배정 수량이 남은 대기만 (findAllocationCandidatesForUpdate와 같은 조건)
        return terminateAll(waitlistMapper.findAllocationCandidatesForUpdate(productId), WaitlistStatus.CLOSED);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findClosableProductIds(long afterProductId, int limit) {
        return waitlistMapper.findClosableProductIds(LocalDateTime.now(clock), afterProductId, limit);
    }

    /**
     * 잠근 대기들을 끝낸다. 미배정 수량만큼 대기 한도를 먼저 돌려준다. (잠금 순서: waitlists → quotas, 대기·배정 변경 예외)
     */
    private int terminateAll(List<Waitlist> waitlists, WaitlistStatus status) {
        for (Waitlist waitlist : waitlists) {
            int remaining = waitlist.getRemainingQuantity();
            if (remaining > 0) {
                quotaService.releaseWaiting(waitlist.getProductId(), waitlist.getUserId(), remaining);
            }
            if (waitlistMapper.terminate(waitlist.getWaitlistId(), status, remaining) == 0) {
                throw new IllegalStateException(
                        "잠금 아래에서 대기 상태가 달라졌습니다. waitlistId=%d".formatted(waitlist.getWaitlistId()));
            }
        }
        return waitlists.size();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void completeIfFulfilled(Long waitlistId) {
        waitlistMapper.completeIfFulfilled(waitlistId);
    }

    /**
     * 판매 기간 안에서만 대기 신청을 받는다. 시작 시각 정각부터 가능, 종료 시각 정각부터 불가. (POL-ORD-001과 같은 경계)
     * - 판매 시작 전: 구매가 불가능한 시점의 대기는 판매 시작 전 상품 수정(한도·초기 재고·삭제)과 어긋난다. (12/22 A 합의)
     * - 판매 종료 후: 신규·추가 수량 대기 신청 금지 (POL-END-002)
     */
    private void validateSalePeriod(Long eventId) {
        EventDetailResponse event = eventService.getEventDetail(eventId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (now.isBefore(event.getStartAt())) {
            throw new BusinessException(WaitlistErrorCode.SALE_NOT_STARTED);
        }
        if (!now.isBefore(event.getEndAt())) {
            throw new BusinessException(WaitlistErrorCode.SALE_ENDED);
        }
    }

    /**
     * waitlists의 UNIQUE 제약은 두 개라 위반한 제약 이름으로 원인을 구분한다. 어느 경우든 예외로 한도 변경까지 롤백된다.
     * - uk_waitlists_idempotency: 같은 키로 다른 상품을 동시에 신청한 경우 → 409 IDEMPOTENCY_KEY_CONFLICT
     * - 그 밖(uk_waitlists_sequence): 재고 행 잠금 아래에서는 생길 수 없는 순번 중복. 정합성 오류라 500으로 남긴다.
     */
    private RuntimeException translateDuplicateKey(DuplicateKeyException e, Long productId, long queueSequence) {
        String message = e.getMostSpecificCause().getMessage();
        if (message != null && message.contains(IDEMPOTENCY_UNIQUE_KEY)) {
            return new BusinessException(WaitlistErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        return new IllegalStateException(
                "대기 순번 중복 등 예상하지 못한 UNIQUE 위반: productId=%d, queueSequence=%d"
                        .formatted(productId, queueSequence), e);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<WaitlistResponse> getMyWaitlists(Long userId, WaitlistSearchRequest request) {
        List<WaitlistResponse> content = waitlistMapper
                .findAllByUserId(userId, request.status(), request.offset(), request.size())
                .stream()
                .map(waitlist -> WaitlistResponse.of(waitlist, waitlist.getCurrentRank()))
                .toList();
        long totalElements = waitlistMapper.countByUserId(userId, request.status());

        return PageResponse.of(content, request.page(), request.size(), totalElements);
    }

    @Override
    @Transactional(readOnly = true)
    public WaitlistResponse getWaitlist(Long userId, Long waitlistId) {
        Waitlist waitlist = findOwnedWaitlist(waitlistId, userId);

        Long currentRank = null;
        if (waitlist.isActive() && waitlist.getRemainingQuantity() > 0) {
            currentRank = waitlistMapper.countAhead(waitlist.getProductId(), waitlist.getQueueSequence()) + 1;
        }
        return WaitlistResponse.of(waitlist, currentRank);
    }

    /**
     * 미배정 수량 감소. 순번은 유지하고 줄인 만큼 한도를 복구한다. (POL-WAIT-006, POL-WAIT-010)
     */
    @Override
    @Transactional
    public WaitlistResponse decreaseQuantity(Long userId, Long waitlistId, int newQuantity) {
        Waitlist waitlist = findChangeableWaitlist(waitlistId, userId);
        int currentRemaining = waitlist.getRemainingQuantity();
        if (newQuantity >= currentRemaining) {
            throw new BusinessException(WaitlistErrorCode.INVALID_DECREASE_QUANTITY);
        }

        inventoryService.lockByProductId(waitlist.getProductId());

        // 잠금을 기다리는 동안 배정·취소·감소로 바뀌었을 수 있다. 최신 상태로 다시 검증한다.
        Waitlist locked = lockChangeableWaitlist(waitlistId);
        int lockedRemaining = locked.getRemainingQuantity();
        if (newQuantity >= lockedRemaining) {
            throw new BusinessException(WaitlistErrorCode.INVALID_DECREASE_QUANTITY);
        }

        quotaService.releaseWaiting(locked.getProductId(), userId, lockedRemaining - newQuantity);

        // 행 잠금 아래라 0건은 정상 흐름에서 생기지 않는다. 생기면 예외로 한도 복구까지 롤백
        if (waitlistMapper.updateRemainingQuantity(waitlistId, lockedRemaining, newQuantity) == 0) {
            throw new BusinessException(WaitlistErrorCode.WAITLIST_CONCURRENTLY_MODIFIED);
        }

        locked.decreaseRemaining(newQuantity);
        return WaitlistResponse.from(locked);
    }

    /**
     * 대기 취소. 미배정 수량만큼 한도를 복구한다. 이미 배정된 수량은 배정 건에서 따로 처리한다. (POL-WAIT-009, 010)
     */
    @Override
    @Transactional
    public void cancel(Long userId, Long waitlistId) {
        Waitlist waitlist = findChangeableWaitlist(waitlistId, userId);

        inventoryService.lockByProductId(waitlist.getProductId());

        // 잠금을 기다리는 동안 이미 취소·배정됐을 수 있다. 최신 상태로 다시 검증한다.
        Waitlist locked = lockChangeableWaitlist(waitlistId);
        int lockedRemaining = locked.getRemainingQuantity();

        quotaService.releaseWaiting(locked.getProductId(), userId, lockedRemaining);

        // 행 잠금 아래라 0건은 정상 흐름에서 생기지 않는다. 생기면 예외로 한도 복구까지 롤백
        if (waitlistMapper.cancel(waitlistId, lockedRemaining) == 0) {
            throw new BusinessException(WaitlistErrorCode.WAITLIST_CONCURRENTLY_MODIFIED);
        }
    }

    private WaitlistApplyResult replay(Waitlist existing, Long productId, int quantity) {
        if (!existing.isSameRequest(productId, quantity)) {
            throw new BusinessException(WaitlistErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        }
        return new WaitlistApplyResult(WaitlistResponse.from(existing), false);
    }

    private Waitlist findWaitlist(Long waitlistId) {
        return waitlistMapper.findById(waitlistId)
                .orElseThrow(() -> new BusinessException(WaitlistErrorCode.WAITLIST_NOT_FOUND));
    }

    private Waitlist findOwnedWaitlist(Long waitlistId, Long userId) {
        Waitlist waitlist = findWaitlist(waitlistId);
        if (!waitlist.isOwnedBy(userId)) {
            throw new BusinessException(WaitlistErrorCode.WAITLIST_ACCESS_DENIED);
        }
        return waitlist;
    }

    /**
     * 수량 감소·취소가 가능한 대기: 본인 것, ACTIVE, 미배정 수량 있음.
     */
    /**
     * 잠금 전 사전 검증. 명백히 바꿀 수 없는 요청은 재고 잠금을 잡지 않고 바로 거절한다.
     * 이 조회는 트랜잭션의 스냅샷이라 잠금 이후 판단에는 쓰지 않는다. (lockChangeableWaitlist로 다시 읽는다)
     */
    private Waitlist findChangeableWaitlist(Long waitlistId, Long userId) {
        Waitlist waitlist = findOwnedWaitlist(waitlistId, userId);
        validateChangeable(waitlist);
        return waitlist;
    }

    /**
     * 재고 잠금 이후 대기 행을 FOR UPDATE로 다시 읽어 최신 상태를 검증한다.
     * REPEATABLE READ에서 일반 SELECT는 처음 읽은 스냅샷을 계속 보므로, 잠금 읽기로 커밋된 최신 값을 본다.
     * 잠금 순서: inventories → waitlists → user_product_quotas (대기 변경 예외, transaction-policy.md)
     */
    private Waitlist lockChangeableWaitlist(Long waitlistId) {
        Waitlist waitlist = waitlistMapper.findByIdForUpdate(waitlistId)
                .orElseThrow(() -> new BusinessException(WaitlistErrorCode.WAITLIST_NOT_FOUND));
        validateChangeable(waitlist);
        return waitlist;
    }

    private static void validateChangeable(Waitlist waitlist) {
        if (!waitlist.isActive()) {
            throw new BusinessException(WaitlistErrorCode.WAITLIST_NOT_ACTIVE);
        }
        if (waitlist.getRemainingQuantity() == 0) {
            throw new BusinessException(WaitlistErrorCode.NO_REMAINING_QUANTITY);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveWaitlist(Long userId) {
        return waitlistMapper.countByUserId(userId, WaitlistStatus.ACTIVE) > 0;
    }
}
