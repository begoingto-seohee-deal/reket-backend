package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.exception.AllocationErrorCode;
import com.goingon.reketbackend.domain.allocation.service.WaitlistOrderCreator.WaitlistOrderCommand;
import com.goingon.reketbackend.domain.allocation.scheduler.AllocationExpiryScheduler;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

/**
 * 배정 확정·거절·만료를 A의 실제 재고·한도 구현과 함께 실행한다. (#39)
 * 주문 생성(A, 미구현)만 mock이다. 그래서 확정 시 재고 hold → confirmed, 한도 held → confirmed는 여기서 검증하지 않는다.
 * 재고 반환 이벤트는 @RecordApplicationEvents로 발행 여부만 본다(롤백 테스트라 AFTER_COMMIT 리스너는 돌지 않는다).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
@RecordApplicationEvents
class AllocationResolveFlowTest {

    private static final int TOTAL_STOCK = 10;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private AllocationExpiryScheduler expiryScheduler;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    @Autowired
    private ApplicationEvents events;

    @MockitoBean
    private WaitlistOrderCreator waitlistOrderCreator;

    private Long buyerA;
    private Long buyerB;
    private Long productId;

    @BeforeEach
    void setUp() {
        buyerA = createUser("resolve-a@reket.com");
        buyerB = createUser("resolve-b@reket.com");
        Long sellerId = createUser("resolve-seller@reket.com");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '확정 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        Long storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '확정 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        Long eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '확정 모찌', 3000, 5)",
                eventId);
        productId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, 0, 0, ?, 0)""", productId, TOTAL_STOCK, TOTAL_STOCK);
    }

    @Test
    @DisplayName("거절하면 재고는 hold → pending, 한도 held 반환, REJECTED와 처리 시각이 남고 재고 반환 이벤트가 발행된다")
    void reject() {
        Long allocationId = allocateTo(buyerA, 2);

        var response = allocationService.reject(buyerA, allocationId);

        assertThat(response.status().name()).isEqualTo("REJECTED");
        assertThat(response.resolvedAt()).isNotNull();
        assertInventory(0, 0, TOTAL_STOCK - 2, 2);
        assertQuota(buyerA, 0, 0);
        assertThat(historyCount("ALLOCATION_REJECTED")).isEqualTo(1);
        assertThat(events.stream(StockReturnedEvent.class)).containsExactly(new StockReturnedEvent(productId));
    }

    @Test
    @DisplayName("거절로 돌아온 재고는 다음 배정 실행에서 다음 대기자에게 간다 (POL-ALC-019, 5.5.14)")
    void rejectedStockGoesToNextWaiter() {
        Long allocationA = allocateTo(buyerA, 2);
        Long waitB = apply(buyerB, 2, "b-1");
        allocationService.reject(buyerA, allocationA);

        allocationService.allocate(productId);   // 실제로는 커밋 후 리스너가 실행

        assertThat(remaining(waitB)).isZero();
        assertQuota(buyerB, 0, 2);
        assertInventory(0, 2, TOTAL_STOCK - 2, 0);
    }

    @Test
    @DisplayName("이미 거절한 배정을 다시 거절·확정하면 409 ALLOCATION_NOT_RESERVED")
    void resolveOnlyOnce() {
        Long allocationId = allocateTo(buyerA, 2);
        allocationService.reject(buyerA, allocationId);

        assertErrorCode(() -> allocationService.reject(buyerA, allocationId), AllocationErrorCode.ALLOCATION_NOT_RESERVED);
        assertErrorCode(() -> allocationService.confirm(buyerA, allocationId), AllocationErrorCode.ALLOCATION_NOT_RESERVED);
        assertQuota(buyerA, 0, 0);   // 한도를 두 번 돌려주지 않는다
    }

    @Test
    @DisplayName("확정하면 주문 생성(A)을 호출하고 CONFIRMED가 되며, 전량 배정·확정된 대기는 COMPLETED가 된다")
    void confirmCompletesWaitlist() {
        Long waitA = apply(buyerA, 2, "a-1");
        returnStock(2);
        allocationService.allocate(productId);
        Long allocationId = allocationIdOf(waitA);
        given(waitlistOrderCreator.createWaitlistOrder(any())).willReturn(777L);

        var response = allocationService.confirm(buyerA, allocationId);

        // 주문 쪽에 배정 시각·만료 시각과, 배정 resolved_at과 같은 확정 시각을 넘긴다 (orders NOT NULL 컬럼용)
        ArgumentCaptor<WaitlistOrderCommand> captor = ArgumentCaptor.forClass(WaitlistOrderCommand.class);
        verify(waitlistOrderCreator).createWaitlistOrder(captor.capture());
        WaitlistOrderCommand command = captor.getValue();
        assertThat(command.userId()).isEqualTo(buyerA);
        assertThat(command.allocationId()).isEqualTo(allocationId);
        assertThat(command.productId()).isEqualTo(productId);
        assertThat(command.quantity()).isEqualTo(2);
        assertThat(command.allocatedAt()).isEqualTo(timestamp("allocated_at", allocationId));
        assertThat(command.expiresAt()).isEqualTo(timestamp("expires_at", allocationId));
        // confirmedAt은 Java now(나노초)이고 DB resolved_at은 DATETIME(6)으로 마이크로초 반올림되어 저장되므로 마이크로초 단위로 비교한다 (#52)
        assertThat(command.confirmedAt())
                .isCloseTo(timestamp("resolved_at", allocationId), within(1, ChronoUnit.MICROS));
        assertThat(response.orderId()).isEqualTo(777L);
        assertThat(response.allocation().status().name()).isEqualTo("CONFIRMED");
        assertThat(waitlistStatus(waitA)).isEqualTo("COMPLETED");
        assertThat(events.stream(StockReturnedEvent.class)).isEmpty();
    }

    @Test
    @DisplayName("부분 배정만 확정하면 남은 수량이 있어 대기는 ACTIVE로 남는다")
    void confirmPartialKeepsWaitlistActive() {
        Long waitA = apply(buyerA, 3, "a-1");
        returnStock(2);
        allocationService.allocate(productId);
        Long allocationId = allocationIdOf(waitA);

        allocationService.confirm(buyerA, allocationId);

        assertThat(waitlistStatus(waitA)).isEqualTo("ACTIVE");
        assertThat(remaining(waitA)).isEqualTo(1);
    }

    @Test
    @DisplayName("만료 스케줄러는 만료 시각이 지난 RESERVED 배정을 EXPIRED로 바꾸고 재고·한도를 돌려준다 (POL-ALC-014)")
    void schedulerExpiresOverdueAllocation() {
        Long allocationId = allocateTo(buyerA, 2);
        makeOverdue(allocationId);

        expiryScheduler.expireAllocations();

        assertThat(allocationStatus(allocationId)).isEqualTo("EXPIRED");
        assertInventory(0, 0, TOTAL_STOCK - 2, 2);
        assertQuota(buyerA, 0, 0);
        assertThat(historyCount("ALLOCATION_EXPIRED")).isEqualTo(1);
        assertThat(events.stream(StockReturnedEvent.class)).containsExactly(new StockReturnedEvent(productId));
    }

    @Test
    @DisplayName("만료 시각 전이면 만료하지 않고, 만료 시각이 지난 배정은 확정할 수 없다")
    void expiryBoundary() {
        Long allocationId = allocateTo(buyerA, 2);
        assertThat(allocationService.expire(allocationId)).isFalse();
        assertThat(allocationStatus(allocationId)).isEqualTo("RESERVED");

        makeOverdue(allocationId);
        assertErrorCode(() -> allocationService.confirm(buyerA, allocationId), AllocationErrorCode.ALLOCATION_EXPIRED);
    }

    @Test
    @DisplayName("남의 배정은 조회·확정·거절할 수 없다")
    void ownerOnly() {
        Long allocationId = allocateTo(buyerA, 2);

        assertErrorCode(() -> allocationService.getAllocation(buyerB, allocationId), AllocationErrorCode.ALLOCATION_ACCESS_DENIED);
        assertErrorCode(() -> allocationService.reject(buyerB, allocationId), AllocationErrorCode.ALLOCATION_ACCESS_DENIED);
        assertThat(allocationStatus(allocationId)).isEqualTo("RESERVED");
    }

    // ---- 도구 ----

    /** 대기 신청 → 재고 반환 → 배정까지 하고 배정 ID를 돌려준다 */
    private Long allocateTo(Long userId, int quantity) {
        Long waitlistId = apply(userId, quantity, "alloc-" + userId);
        returnStock(quantity);
        allocationService.allocate(productId);
        return allocationIdOf(waitlistId);
    }

    private Long apply(Long userId, int quantity, String key) {
        return waitlistService.apply(userId, new WaitlistApplyRequest(productId, quantity), key).waitlist().waitlistId();
    }

    private void returnStock(int quantity) {
        jdbcTemplate.update("""
                UPDATE inventories SET confirmed_stock = confirmed_stock - ?, pending_stock = pending_stock + ?
                WHERE product_id = ?""", quantity, quantity, productId);
    }

    private void makeOverdue(Long allocationId) {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("UPDATE stock_allocations SET allocated_at = ?, expires_at = ? WHERE allocation_id = ?",
                now.minusHours(4), now.minusHours(1), allocationId);
    }

    private Long allocationIdOf(Long waitlistId) {
        return jdbcTemplate.queryForObject(
                "SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ?", Long.class, waitlistId);
    }

    private LocalDateTime timestamp(String column, Long allocationId) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM stock_allocations WHERE allocation_id = ?", LocalDateTime.class, allocationId);
    }

    private String allocationStatus(Long allocationId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM stock_allocations WHERE allocation_id = ?", String.class, allocationId);
    }

    private String waitlistStatus(Long waitlistId) {
        return jdbcTemplate.queryForObject("SELECT status FROM waitlists WHERE waitlist_id = ?", String.class, waitlistId);
    }

    private Integer remaining(Long waitlistId) {
        return jdbcTemplate.queryForObject(
                "SELECT remaining_quantity FROM waitlists WHERE waitlist_id = ?", Integer.class, waitlistId);
    }

    private void assertInventory(int available, int hold, int confirmed, int pending) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT total_stock, available_stock, hold_stock, confirmed_stock, pending_stock FROM inventories WHERE product_id = ?",
                productId);
        assertThat(row.get("available_stock")).isEqualTo(available);
        assertThat(row.get("hold_stock")).isEqualTo(hold);
        assertThat(row.get("confirmed_stock")).isEqualTo(confirmed);
        assertThat(row.get("pending_stock")).isEqualTo(pending);
        assertThat(row.get("total_stock")).isEqualTo(available + hold + confirmed + pending);
    }

    private void assertQuota(Long userId, int waiting, int held) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT waiting_quantity, held_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
                productId, userId);
        assertThat(row.get("waiting_quantity")).isEqualTo(waiting);
        assertThat(row.get("held_quantity")).isEqualTo(held);
    }

    private Integer historyCount(String eventType) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_histories WHERE product_id = ? AND event_type = ?",
                Integer.class, productId, eventType);
    }

    private static void assertErrorCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                        AllocationErrorCode expected) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(expected);
    }

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "확정", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
