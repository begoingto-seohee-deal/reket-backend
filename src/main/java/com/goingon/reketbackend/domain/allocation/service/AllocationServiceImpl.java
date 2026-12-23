package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.dto.request.AllocationSearchRequest;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationConfirmResponse;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationResponse;
import com.goingon.reketbackend.domain.allocation.entity.AllocationDetail;
import com.goingon.reketbackend.domain.allocation.entity.AllocationStatus;
import com.goingon.reketbackend.domain.allocation.entity.StockAllocation;
import com.goingon.reketbackend.domain.allocation.exception.AllocationErrorCode;
import com.goingon.reketbackend.domain.allocation.service.WaitlistOrderCreator.WaitlistOrderCommand;
import com.goingon.reketbackend.domain.allocation.mapper.AllocationMapper;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.ReleaseReason;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.notification.service.NotificationService;
import com.goingon.reketbackend.domain.notification.service.NotificationService.AllocationReservedNotice;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService.AllocationCandidate;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 취소·만료로 생긴 보류 재고를 기존 대기자에게 배정하고(POL-ALC-001~012, 019, 020), 배정의 확정·거절·만료를 처리한다(POL-ALC-008, 013, 014).
 * <p>
 * 잠금 순서: inventories → products(FOR SHARE) → waitlists(FOR UPDATE, 대기·배정 변경 예외)
 * → (대기자마다) user_product_quotas → waitlists → stock_allocations INSERT → inventories 재UPDATE → notifications INSERT.
 * 같은 상품의 배정·대기 변경은 모두 재고 행을 먼저 잠가 상품 단위로 직렬화되므로, 그 뒤 순서는 서로 경쟁하지 않는다.
 * <p>
 * 중복 배정 방어 (allocation-duplicate-defense):
 * 1차 - 재고 잠금 후 보류 수량·대기 상태를 최신으로 읽고 계산한다. 같은 상품의 다른 실행은 재고 잠금에서 기다린다.
 * 2차 - 조건부 UPDATE와 영향 행 수 검증. 하나라도 0건이면 예외로 전체 롤백한다.
 *       재고 pending_stock >= 수량(holdPendingStock), 한도 waiting_quantity >= 수량(moveWaitingToHeld),
 *       대기 미배정 수량 = 읽은 값(reduceForAllocation).
 * 참고 - ALLOC_HOLD:{allocationId} movement_key UNIQUE는 같은 배정을 두 번 hold하는 버그만 막는다.
 *       allocationId는 배정마다 새로 생기므로 중복 실행(같은 재고를 두 번 배정)을 막는 장치는 아니다. (PR #37 리뷰)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AllocationServiceImpl implements AllocationService {

    private final AllocationMapper allocationMapper;
    private final InventoryService inventoryService;
    private final QuotaService quotaService;
    private final WaitlistService waitlistService;
    private final ProductService productService;
    private final EventService eventService;
    private final WaitlistOrderCreator waitlistOrderCreator;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Override
    @Transactional
    public AllocationResult allocate(Long productId) {
        // 1. 재고 행 잠금 (상품 단위 직렬화). 잠금 읽기라 이후 일반 조회는 잠금 이후의 최신 값을 본다.
        StockSnapshot stock = inventoryService.lockByProductId(productId);
        int pending = stock.pendingStock();
        if (pending == 0) {
            return AllocationResult.nothing();
        }

        // 2. 재배정 마감 확인. 마감 정각부터는 새로 배정하지 않고 마감 처리한다. (POL-END-006, 008, 009)
        //    판매 종료 후라도 마감 전이면 계속 배정한다. (POL-END-004, 005)
        LocalDateTime now = LocalDateTime.now(clock);
        if (isAllocationClosed(productId, now)) {
            closeAfterDeadline(productId, pending);
            return AllocationResult.releasedOnly(pending);
        }

        // 3. 대기 순번대로 나눠 준다.
        List<AllocationCandidate> candidates = waitlistService.lockAllocationCandidates(productId);
        Set<Long> usersWithReserved = new HashSet<>(allocationMapper.findUserIdsWithReserved(productId));

        String productName = null; // 실제 배정이 생길 때 한 번만 읽는다
        int left = pending;
        int allocated = 0;
        int count = 0;
        int held = 0;
        for (AllocationCandidate candidate : candidates) {
            if (left == 0) {
                break;
            }
            int share = Math.min(left, candidate.remainingQuantity());

            // 미확정 배정이 있으면 추가 배정하지 않고, 순번을 지키기 위해 그 몫을 보류한다.
            // 보류분은 pending에 남아 후순위 대기자와 신규 구매자가 가져가지 못한다. (POL-ALC-009~011)
            if (usersWithReserved.contains(candidate.userId())) {
                held += share;
                left -= share;
                continue;
            }

            if (productName == null) {
                productName = allocationMapper.findProductName(productId);
            }
            reserve(productId, productName, candidate, share, now);
            usersWithReserved.add(candidate.userId()); // 같은 사용자의 뒤쪽 대기는 이번 실행에서 보류
            left -= share;
            allocated += share;
            count++;
        }

        // 4. 보류분을 빼고도 남았는데 더 줄 대기자가 없으면 판매 가능 재고로 돌린다. (POL-ALC-020)
        if (left > 0) {
            releasePending(productId, left);
        }

        log.info("보류 재고 배정 productId={}, pending={}, allocated={}({}건), held={}, released={}",
                productId, pending, allocated, count, held, left);
        return new AllocationResult(allocated, count, held, left);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AllocationResponse> getMyAllocations(Long userId, AllocationSearchRequest request) {
        List<AllocationResponse> content = allocationMapper
                .findAllByUserId(userId, request.status(), request.offset(), request.size())
                .stream()
                .map(AllocationResponse::from)
                .toList();
        long totalElements = allocationMapper.countByUserId(userId, request.status());
        return PageResponse.of(content, request.page(), request.size(), totalElements);
    }

    @Override
    @Transactional(readOnly = true)
    public AllocationResponse getAllocation(Long userId, Long allocationId) {
        return AllocationResponse.from(findOwned(allocationId, userId));
    }

    /**
     * 잠금 순서: inventories → stock_allocations(FOR UPDATE, 대기·배정 변경 예외)
     * → orders/order_items·inventories·quotas(A, 주문 생성) → stock_allocations → waitlists
     */
    @Override
    @Transactional
    public AllocationConfirmResponse confirm(Long userId, Long allocationId) {
        LocalDateTime now = LocalDateTime.now(clock);
        // 잠금 전 사전 검증: 명백히 안 되는 요청은 재고 잠금 없이 거절한다
        AllocationDetail found = findOwned(allocationId, userId);
        validateResolvable(found, now);

        inventoryService.lockByProductId(found.getProductId());
        AllocationDetail locked = lockResolvable(allocationId, now);

        Long orderId = waitlistOrderCreator.createWaitlistOrder(new WaitlistOrderCommand(
                userId, allocationId, locked.getProductId(), locked.getQuantity(),
                locked.getAllocatedAt(), locked.getExpiresAt(), now));
        resolve(allocationId, AllocationStatus.CONFIRMED, now);
        waitlistService.completeIfFulfilled(locked.getWaitlistId());

        return new AllocationConfirmResponse(AllocationResponse.from(findDetail(allocationId)), orderId);
    }

    @Override
    @Transactional
    public AllocationResponse reject(Long userId, Long allocationId) {
        LocalDateTime now = LocalDateTime.now(clock);
        AllocationDetail found = findOwned(allocationId, userId);
        validateResolvable(found, now);

        inventoryService.lockByProductId(found.getProductId());
        AllocationDetail locked = lockResolvable(allocationId, now);
        release(locked, AllocationStatus.REJECTED, ReleaseReason.REJECTED, now);
        return AllocationResponse.from(findDetail(allocationId));
    }

    @Override
    @Transactional
    public boolean expire(Long allocationId) {
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<AllocationDetail> found = allocationMapper.findDetailById(allocationId);
        if (found.isEmpty() || !found.get().isReserved()) {
            return false;
        }

        inventoryService.lockByProductId(found.get().getProductId());
        AllocationDetail locked = allocationMapper.findDetailByIdForUpdate(allocationId).orElseThrow();
        // 잠금을 기다리는 동안 확정·거절됐거나, 아직 만료 시각 전이면 할 일이 없다
        if (!locked.isReserved() || !locked.isExpiredAt(now)) {
            return false;
        }
        release(locked, AllocationStatus.EXPIRED, ReleaseReason.EXPIRED, now);
        return true;
    }

    @Override
    @Transactional
    public boolean close(Long productId) {
        StockSnapshot stock = inventoryService.lockByProductId(productId);
        if (!isAllocationClosed(productId, LocalDateTime.now(clock))) {
            return false;
        }
        closeAfterDeadline(productId, stock.pendingStock());
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findClosableProductIds(long afterProductId, int limit) {
        return waitlistService.findClosableProductIds(afterProductId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findExpiredAllocationIds(long afterAllocationId, int limit) {
        return allocationMapper.findExpiredIds(LocalDateTime.now(clock), afterAllocationId, limit);
    }

    /**
     * 거절·만료 공통 (재고·배정 행을 잠근 뒤 호출):
     * 정합성 검사(POL-ALC-016) → hold → pending, 한도 held 반환, 배정 종료
     * → 같은 사용자·상품의 남은 대기 취소(POL-ALC-015) → 커밋 후 다음 대기자 재배정 (POL-ALC-019, 5.5.14)
     */
    @Override
    @Transactional(readOnly = true)
    public boolean hasReservedAllocation(Long userId) {
        return allocationMapper.countByUserId(userId, AllocationStatus.RESERVED) > 0;
    }

    private void release(AllocationDetail allocation, AllocationStatus status, ReleaseReason reason, LocalDateTime now) {
        Long productId = allocation.getProductId();
        verifyNoOtherReserved(allocation);
        // 재고 hold → pending (movement_key ALLOC_RETURN:{allocationId})
        inventoryService.returnAllocationToPending(productId, allocation.getAllocationId(), allocation.getQuantity(), reason);
        quotaService.releaseHeld(productId, allocation.getUserId(), allocation.getQuantity());
        resolve(allocation.getAllocationId(), status, now);
        // 거절·만료는 이 상품을 더 원하지 않는다는 뜻으로 보고 남은 대기를 모두 끝낸다.
        // 이 사용자 몫으로 보류해 둔 재고도 함께 풀려 다음 배정에서 후순위에게 간다.
        waitlistService.cancelRemainingOfUser(productId, allocation.getUserId());
        // 커밋 후 StockReturnedEventListener가 새 트랜잭션에서 배정한다. 롤백되면 발행되지 않는다.
        eventPublisher.publishEvent(new StockReturnedEvent(productId));
    }

    /**
     * POL-ALC-009(미확정 배정이 있으면 추가 배정 안 함) 때문에 같은 사용자·상품의 다른 RESERVED 배정은 생길 수 없다.
     * 그래서 POL-ALC-016(관련 미확정 배정 취소)은 실행할 일이 없고, 발견되면 정합성 오류로 보고 전체를 롤백한다. (2026-12-22 회의록 2번)
     */
    private void verifyNoOtherReserved(AllocationDetail allocation) {
        List<Long> others = allocationMapper.findOtherReservedIdsForUpdate(
                allocation.getProductId(), allocation.getUserId(), allocation.getAllocationId());
        if (!others.isEmpty()) {
            log.error("같은 사용자·상품에 미확정 배정이 여러 건 있습니다. allocationId={}, others={}",
                    allocation.getAllocationId(), others);
            throw new IllegalStateException(
                    "같은 사용자·상품에 미확정 배정이 여러 건 있습니다. allocationId=%d, others=%s"
                            .formatted(allocation.getAllocationId(), others));
        }
    }

    /**
     * 재배정 마감 시각이 지났는지. 판매 시작 후에는 이벤트 일정이 바뀌지 않으므로(10분 규칙, #33) 잠금 없이 읽는다.
     */
    private boolean isAllocationClosed(Long productId, LocalDateTime now) {
        Long eventId = productService.getEventIdForShare(productId);
        return !now.isBefore(eventService.getEventDetail(eventId).getAllocationEndAt());
    }

    /**
     * 마감 처리: 미배정 대기 CLOSED + 대기 한도 반환(POL-END-008), 보류 재고 → 판매 가능(POL-END-009).
     * RESERVED 배정은 건드리지 않는다. 이후 거절·만료로 돌아오는 재고는 다시 이 처리로 판매 가능 재고가 된다. (POL-END-007)
     */
    private void closeAfterDeadline(Long productId, int pending) {
        int closed = waitlistService.closeRemaining(productId);
        if (pending > 0) {
            releasePending(productId, pending);
        }
        log.info("재배정 마감 처리 productId={}, closedWaitlists={}, releasedPending={}", productId, closed, pending);
    }

    private void resolve(Long allocationId, AllocationStatus status, LocalDateTime now) {
        // 배정 행을 잠근 뒤라 0건이면 정합성 오류. 예외로 이 트랜잭션의 재고·한도 변경까지 롤백한다.
        if (allocationMapper.resolve(allocationId, status, now) != 1) {
            throw new IllegalStateException(
                    "잠금 아래에서 배정 상태가 바뀌었습니다. allocationId=%d, to=%s".formatted(allocationId, status));
        }
    }

    private AllocationDetail findDetail(Long allocationId) {
        return allocationMapper.findDetailById(allocationId)
                .orElseThrow(() -> new BusinessException(AllocationErrorCode.ALLOCATION_NOT_FOUND));
    }

    private AllocationDetail findOwned(Long allocationId, Long userId) {
        AllocationDetail allocation = findDetail(allocationId);
        if (!allocation.isOwnedBy(userId)) {
            throw new BusinessException(AllocationErrorCode.ALLOCATION_ACCESS_DENIED);
        }
        return allocation;
    }

    /**
     * 재고 잠금 이후 배정 행을 FOR UPDATE로 다시 읽어 최신 상태로 검증한다.
     * REPEATABLE READ에서 잠금 전에 읽은 값은 스냅샷이라, 잠금을 기다리는 동안 커밋된 확정·거절·만료를 보지 못한다. (#30과 같은 문제)
     */
    private AllocationDetail lockResolvable(Long allocationId, LocalDateTime now) {
        AllocationDetail locked = allocationMapper.findDetailByIdForUpdate(allocationId)
                .orElseThrow(() -> new BusinessException(AllocationErrorCode.ALLOCATION_NOT_FOUND));
        validateResolvable(locked, now);
        return locked;
    }

    private static void validateResolvable(AllocationDetail allocation, LocalDateTime now) {
        if (!allocation.isReserved()) {
            throw new BusinessException(AllocationErrorCode.ALLOCATION_NOT_RESERVED);
        }
        if (allocation.isExpiredAt(now)) {
            throw new BusinessException(AllocationErrorCode.ALLOCATION_EXPIRED);
        }
    }

    private void reserve(Long productId, String productName, AllocationCandidate candidate, int quantity,
                         LocalDateTime now) {
        // 대기 수량 → 확보 수량 (POL-LMT-006)
        quotaService.moveWaitingToHeld(productId, candidate.userId(), quantity);
        // 미배정 수량 감소, 순번 유지 (POL-ALC-004, 005)
        waitlistService.reduceForAllocation(candidate.waitlistId(), candidate.remainingQuantity(), quantity);
        // 배정 생성 후 그 ID로 pending → hold 이동 (movement_key ALLOC_HOLD:{allocationId}, 이력 식별용)
        StockAllocation allocation = StockAllocation.reserve(candidate.waitlistId(), quantity, now);
        allocationMapper.insert(allocation);
        inventoryService.holdPendingStock(productId, allocation.getAllocationId(), quantity);
        // 배정 알림 (POL-ALC-007). 같은 트랜잭션에서 DB 저장만 한다.
        notificationService.createAllocationReserved(new AllocationReservedNotice(candidate.userId(),
                allocation.getAllocationId(), productName, quantity, allocation.getExpiresAt()));
    }

    private void releasePending(Long productId, int quantity) {
        // 보류 재고 반환 작업마다 새 키 (transaction-policy.md PENDING_RELEASE)
        inventoryService.releasePendingStock(productId, quantity,
                "PENDING_RELEASE:" + productId + ":" + UUID.randomUUID());
    }
}
