package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.exception.AllocationErrorCode;
import com.goingon.reketbackend.domain.allocation.support.CommittedAllocationFixture;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.exception.WaitlistErrorCode;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;

/**
 * 배정 동시성 (5.5.18, #42). 스레드마다 실제 트랜잭션을 커밋하고, 끝난 뒤 DB 불변식을 확인한다.
 * - 중복 배정 0건(NFR-007), 확정·거절·만료는 한 번만 성공(NFR-009), 재고 보존·한도 일치(NFR-003, 005)
 * - 재고 반환 이벤트 리스너도 실제로 돈다(커밋 후 재배정).
 * - 스레드 수는 DB 커넥션 풀(10) 이내인 8.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AllocationConcurrencyTest {

    private static final int THREADS = 8;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private WaitlistService waitlistService;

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

    @RepeatedTest(3)
    @DisplayName("같은 상품 배정을 동시에 여러 번 실행해도 보류 재고만큼만, 순번대로 한 번씩 배정된다 (NFR-007)")
    void concurrentAllocateHasNoDuplicates() throws Exception {
        List<Long> waitlists = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            waitlists.add(apply(fixture.createUser("buyer" + i), 2));
        }
        fixture.returnStock(productId, 10);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> allocationService.allocate(productId));
        }
        assertThat(runConcurrently(tasks)).allSatisfy(outcome -> assertThat(outcome.error()).isNull());

        assertThat(allocationCount()).isEqualTo(5);
        assertThat(fixture.inventory(productId).get("hold_stock")).isEqualTo(10);
        assertThat(fixture.inventory(productId).get("pending_stock")).isEqualTo(0);
        for (int i = 0; i < 8; i++) {
            // 앞 순번 5명이 2개씩, 뒤 3명은 그대로
            assertThat(fixture.remaining(waitlists.get(i))).isEqualTo(i < 5 ? 0 : 2);
        }
        fixture.assertInvariants(productId, false);
    }

    @RepeatedTest(3)
    @DisplayName("같은 배정에 확정과 거절이 동시에 오면 하나만 성공한다 (NFR-009)")
    void confirmAndRejectOnlyOneWins() throws Exception {
        Long buyer = fixture.createUser("buyer");
        Long allocationId = allocate(buyer, 2);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(i % 2 == 0
                    ? () -> allocationService.confirm(buyer, allocationId)
                    : () -> allocationService.reject(buyer, allocationId));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        assertThat(outcomes.stream().filter(outcome -> outcome.error() == null)).hasSize(1);
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error()))
                        .isEqualTo(AllocationErrorCode.ALLOCATION_NOT_RESERVED));
        assertThat(fixture.allocationStatus(allocationId)).isIn("CONFIRMED", "REJECTED");
        // 주문 생성이 mock이라 확정분은 hold에 남는다
        fixture.assertInvariants(productId, true);
    }

    @RepeatedTest(3)
    @DisplayName("만료 스케줄러가 여러 서버에서 동시에 돌아도 한 번만 만료되고 재고·한도도 한 번만 돌아간다")
    void concurrentExpireOnlyOnce() throws Exception {
        Long buyer = fixture.createUser("buyer");
        Long allocationId = allocate(buyer, 2);
        fixture.makeOverdue(allocationId);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> allocationService.expire(allocationId));
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        assertThat(outcomes.stream().filter(outcome -> Boolean.TRUE.equals(outcome.value()))).hasSize(1);
        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(fixture.allocationStatus(allocationId)).isEqualTo("EXPIRED");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM inventory_histories WHERE product_id = ? AND event_type = 'ALLOCATION_EXPIRED'""",
                Integer.class, productId)).isEqualTo(1);
        // 커밋 후 리스너가 재배정 → 받을 대기가 없어 판매 가능 재고로 반환
        assertThat(fixture.inventory(productId).get("available_stock")).isEqualTo(2);
        fixture.assertInvariants(productId, false);
    }

    @RepeatedTest(3)
    @DisplayName("거절과 배정이 동시에 돌아도 재고·한도가 맞고, 정리 후 남은 대기자가 모두 받는다")
    void rejectAndAllocateConcurrently() throws Exception {
        Long buyerA = fixture.createUser("a");
        Long allocationA = allocate(buyerA, 2);
        Long waitB = apply(fixture.createUser("b"), 2);
        Long waitC = apply(fixture.createUser("c"), 2);
        fixture.returnStock(productId, 2);

        List<Callable<Object>> tasks = new ArrayList<>();
        tasks.add(() -> allocationService.reject(buyerA, allocationA));
        for (int i = 1; i < THREADS; i++) {
            tasks.add(() -> allocationService.allocate(productId));
        }
        assertThat(runConcurrently(tasks)).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        fixture.assertInvariants(productId, false);

        allocationService.allocate(productId);   // 남은 보류 재고 정리
        assertThat(fixture.remaining(waitB)).isZero();
        assertThat(fixture.remaining(waitC)).isZero();
        assertThat(fixture.allocationStatus(allocationA)).isEqualTo("REJECTED");
        assertThat(fixture.inventory(productId).get("hold_stock")).isEqualTo(4);
        fixture.assertInvariants(productId, false);
    }

    @RepeatedTest(3)
    @DisplayName("배정과 대기 취소가 동시에 돌아도 한도·미배정 수량·배정이 서로 맞는다")
    void allocateAndCancelWaitlistConcurrently() throws Exception {
        List<Long> buyers = new ArrayList<>();
        List<Long> waitlists = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Long buyer = fixture.createUser("buyer" + i);
            buyers.add(buyer);
            waitlists.add(apply(buyer, 2));
        }
        fixture.returnStock(productId, 6);

        List<Callable<Object>> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            tasks.add(() -> allocationService.allocate(productId));
        }
        for (int i = 0; i < 5; i++) {
            Long buyer = buyers.get(i);
            Long waitlistId = waitlists.get(i);
            tasks.add(() -> {
                waitlistService.cancel(buyer, waitlistId);
                return null;
            });
        }
        List<Outcome> outcomes = runConcurrently(tasks);

        // 배정이 먼저 가져간 대기는 미배정 수량이 0이라 취소할 수 없다
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error()))
                        .isEqualTo(WaitlistErrorCode.NO_REMAINING_QUANTITY));
        fixture.assertInvariants(productId, false);
        allocationService.allocate(productId);   // 남은 보류 재고 정리
        fixture.assertInvariants(productId, false);
        assertThat(fixture.inventory(productId).get("pending_stock")).isEqualTo(0);
    }

    // ---- 도구 ----

    private Long apply(Long userId, int quantity) {
        return waitlistService.apply(userId, new WaitlistApplyRequest(productId, quantity), "key-" + userId)
                .waitlist().waitlistId();
    }

    /** 대기 신청 → 재고 반환 → 배정(커밋)까지 하고 배정 ID를 돌려준다 */
    private Long allocate(Long userId, int quantity) {
        Long waitlistId = apply(userId, quantity);
        fixture.returnStock(productId, quantity);
        allocationService.allocate(productId);
        return fixture.allocationIdOf(waitlistId);
    }

    private Integer allocationCount() {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ?""", Integer.class, productId);
    }

    private record Outcome(Object value, Throwable error) {
    }

    /** 모든 작업을 시작선에 세운 뒤 한꺼번에 출발시키고, 전부 끝날 때까지 기다린다. 30초 넘으면 데드락 의심. */
    private List<Outcome> runConcurrently(List<Callable<Object>> tasks) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Outcome> outcomes = new ArrayList<>();
            for (Future<Object> future : futures) {
                try {
                    outcomes.add(new Outcome(future.get(30, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    outcomes.add(new Outcome(null, e.getCause()));
                } catch (TimeoutException e) {
                    throw new AssertionError("동시 작업이 30초 안에 끝나지 않았습니다. (데드락 의심)", e);
                }
            }
            return outcomes;
        } finally {
            executor.shutdownNow();
        }
    }

    private static ErrorCode errorCodeOf(Throwable error) {
        assertThat(error).isInstanceOf(BusinessException.class);
        return ((BusinessException) error).getErrorCode();
    }
}
