package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.domain.allocation.entity.StockAllocation;
import com.goingon.reketbackend.domain.allocation.mapper.AllocationMapper;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.StockSnapshot;
import com.goingon.reketbackend.domain.product.service.ProductService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService.AllocationCandidate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 취소·만료로 생긴 보류 재고를 기존 대기자에게 배정한다. (POL-ALC-001~012, 019, 020)
 * <p>
 * 잠금 순서: inventories → products(FOR SHARE) → waitlists(FOR UPDATE, 대기·배정 변경 예외)
 * → (대기자마다) user_product_quotas → waitlists → stock_allocations INSERT → inventories 재UPDATE.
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

        // 2. 재배정 마감 확인. 마감 정각부터는 새로 배정하지 않고 보류 재고를 반환한다. (POL-END-006, 009)
        //    마감 후 남은 대기의 CLOSED 처리는 마감 처리(③)가 맡는다.
        LocalDateTime now = LocalDateTime.now(clock);
        Long eventId = productService.getEventIdForShare(productId);
        if (!now.isBefore(eventService.getEventDetail(eventId).getAllocationEndAt())) {
            releasePending(productId, pending);
            return AllocationResult.releasedOnly(pending);
        }

        // 3. 대기 순번대로 나눠 준다.
        List<AllocationCandidate> candidates = waitlistService.lockAllocationCandidates(productId);
        Set<Long> usersWithReserved = new HashSet<>(allocationMapper.findUserIdsWithReserved(productId));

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

            reserve(productId, candidate, share, now);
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

    private void reserve(Long productId, AllocationCandidate candidate, int quantity, LocalDateTime now) {
        // 대기 수량 → 확보 수량 (POL-LMT-006)
        quotaService.moveWaitingToHeld(productId, candidate.userId(), quantity);
        // 미배정 수량 감소, 순번 유지 (POL-ALC-004, 005)
        waitlistService.reduceForAllocation(candidate.waitlistId(), candidate.remainingQuantity(), quantity);
        // 배정 생성 후 그 ID로 pending → hold 이동 (movement_key ALLOC_HOLD:{allocationId}, 이력 식별용)
        StockAllocation allocation = StockAllocation.reserve(candidate.waitlistId(), quantity, now);
        allocationMapper.insert(allocation);
        inventoryService.holdPendingStock(productId, allocation.getAllocationId(), quantity);
    }

    private void releasePending(Long productId, int quantity) {
        // 보류 재고 반환 작업마다 새 키 (transaction-policy.md PENDING_RELEASE)
        inventoryService.releasePendingStock(productId, quantity,
                "PENDING_RELEASE:" + productId + ":" + UUID.randomUUID());
    }
}
