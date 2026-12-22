package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.scheduler.AllocationCloseScheduler;
import com.goingon.reketbackend.domain.allocation.scheduler.AllocationExpiryScheduler;
import com.goingon.reketbackend.domain.allocation.scheduler.PendingAllocationScheduler;
import com.goingon.reketbackend.domain.allocation.support.CommittedAllocationFixture;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;

/**
 * 자동 재배정 전체 시나리오 (5.5.19, #42). 매 단계를 실제로 커밋하고, 재고 반환 이벤트 리스너와 스케줄러 3개를 실제로 돌린다.
 * 주문 생성(A, 미구현)만 mock이라 확정분은 hold에 남는다.
 *
 * <pre>
 * 대기: 민지 3, 준호 2, 서연 2 (순번 순)
 * 1) 주문 취소로 4개 반환 → 리스너: 민지 3, 준호 1(부분, 순번 유지)
 * 2) 민지 거절 → 민지 대기 취소, 3개 반환 → 리스너: 준호는 미확정 배정이 있어 남은 1개 보류, 서연 2
 * 3) 준호 확정 → 보완 스케줄러: 보류했던 1개를 준호에게 (기존 배정 처리 후 보류 재고 배정)
 * 4) 서연 3시간 만료 → 만료 스케줄러 → 리스너: 받을 대기가 없어 판매 가능 재고로
 * 5) 재배정 마감 후 준호 두 번째 배정 만료 → 판매 가능 재고로, 마감 스케줄러는 할 일 없음
 * </pre>
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AllocationScenarioTest {

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private PendingAllocationScheduler pendingScheduler;

    @Autowired
    private AllocationExpiryScheduler expiryScheduler;

    @Autowired
    private AllocationCloseScheduler closeScheduler;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @MockitoBean
    private WaitlistOrderCreator waitlistOrderCreator;

    private CommittedAllocationFixture fixture;
    private Long productId;

    @BeforeEach
    void setUp() {
        fixture = new CommittedAllocationFixture(jdbcTemplate, userMapper, clock);
        productId = fixture.setUpSoldOutProduct();
        given(waitlistOrderCreator.createWaitlistOrder(anyLong(), anyLong(), anyLong(), anyInt())).willReturn(1L);
    }

    @AfterEach
    void tearDown() {
        fixture.cleanUp();
    }

    @Test
    @DisplayName("취소 재고 → 배정·부분 배정 → 거절 → 다음 대기자 재배정·보류 → 확정 후 보류분 배정 → 만료 → 마감")
    void fullReallocationScenario() {
        Long minji = fixture.createUser("minji");
        Long junho = fixture.createUser("junho");
        Long seoyeon = fixture.createUser("seoyeon");
        Long waitMinji = apply(minji, 3);
        Long waitJunho = apply(junho, 2);
        Long waitSeoyeon = apply(seoyeon, 2);

        // 1) 주문 취소로 4개 반환 (A의 주문 취소가 할 일을 흉내: 재고 → pending + 이벤트 발행, 커밋 후 리스너)
        returnStockAndPublish(4);
        Long allocMinji = fixture.allocationIdOf(waitMinji);
        Long allocJunho1 = fixture.allocationIdOf(waitJunho);
        assertThat(fixture.remaining(waitMinji)).isZero();
        assertThat(fixture.remaining(waitJunho)).isEqualTo(1);           // 부분 배정, 순번 유지
        assertThat(fixture.remaining(waitSeoyeon)).isEqualTo(2);
        fixture.assertInvariants(productId, true);

        // 2) 민지 거절 → 남은 대기 취소, 반환 재고 3개 재배정 (커밋 후 리스너)
        allocationService.reject(minji, allocMinji);
        assertThat(fixture.waitlistStatus(waitMinji)).isEqualTo("CANCELLED");
        assertThat(fixture.remaining(waitJunho)).isEqualTo(1);           // 준호는 미확정 배정이 있어 보류
        assertThat(fixture.remaining(waitSeoyeon)).isZero();             // 서연 2개
        assertThat(fixture.inventory(productId).get("pending_stock")).isEqualTo(1);
        fixture.assertInvariants(productId, true);

        // 3) 준호 확정 → 보완 스케줄러가 보류분 1개를 준호에게
        allocationService.confirm(junho, allocJunho1);
        pendingScheduler.allocatePendingStock();
        assertThat(fixture.remaining(waitJunho)).isZero();
        assertThat(fixture.inventory(productId).get("pending_stock")).isEqualTo(0);
        fixture.assertInvariants(productId, true);

        // 4) 서연 만료 → 만료 스케줄러 → 리스너: 받을 대기가 없어 판매 가능 재고로
        Long allocSeoyeon = fixture.allocationIdOf(waitSeoyeon);
        fixture.makeOverdue(allocSeoyeon);
        expiryScheduler.expireAllocations();
        assertThat(fixture.allocationStatus(allocSeoyeon)).isEqualTo("EXPIRED");
        assertThat(fixture.waitlistStatus(waitSeoyeon)).isEqualTo("CANCELLED");
        assertThat(fixture.inventory(productId).get("available_stock")).isEqualTo(2);
        fixture.assertInvariants(productId, true);

        // 5) 재배정 마감 후 준호의 두 번째 배정 만료 → 다음 대기자 없이 판매 가능 재고로
        Long allocJunho2 = jdbcTemplate.queryForObject(
                "SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ? AND status = 'RESERVED'",
                Long.class, waitJunho);
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                UPDATE sale_events e JOIN products p ON p.event_id = e.event_id
                SET e.start_at = ?, e.end_at = ?, e.cancel_deadline_at = ?, e.allocation_end_at = ?
                WHERE p.product_id = ?""",
                now.minusDays(3), now.minusDays(2), now.minusDays(2), now.minusMinutes(1), productId);
        fixture.makeOverdue(allocJunho2);
        expiryScheduler.expireAllocations();
        closeScheduler.closeExpiredProducts();

        assertThat(fixture.allocationStatus(allocJunho1)).isEqualTo("CONFIRMED");   // 확정 구매는 그대로
        assertThat(fixture.allocationStatus(allocJunho2)).isEqualTo("EXPIRED");
        assertThat(fixture.inventory(productId).get("available_stock")).isEqualTo(3);
        assertThat(fixture.inventory(productId).get("pending_stock")).isEqualTo(0);
        fixture.assertInvariants(productId, true);
    }

    private Long apply(Long userId, int quantity) {
        return waitlistService.apply(userId, new WaitlistApplyRequest(productId, quantity), "key-" + userId)
                .waitlist().waitlistId();
    }

    private void returnStockAndPublish(int quantity) {
        transactionTemplate.executeWithoutResult(status -> {
            fixture.returnStock(productId, quantity);
            publisher.publishEvent(new StockReturnedEvent(productId));
        });
    }
}
