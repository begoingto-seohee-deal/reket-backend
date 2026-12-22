package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.scheduler.AllocationCloseScheduler;
import com.goingon.reketbackend.domain.allocation.service.AllocationService.AllocationResult;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 거절·만료 후 정리(POL-ALC-015~018)와 재배정 마감(POL-END-004~009)을 A의 실제 재고·한도와 함께 실행한다. (#41)
 * 주문 생성(A, 미구현)만 mock이다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class AllocationCloseFlowTest {

    private static final int TOTAL_STOCK = 10;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private AllocationCloseScheduler closeScheduler;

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

    private Long buyerA;
    private Long buyerB;
    private Long storeId;
    private Long eventId;
    private Long productId;

    @BeforeEach
    void setUp() {
        buyerA = createUser("close-a@reket.com");
        buyerB = createUser("close-b@reket.com");
        Long sellerId = createUser("close-seller@reket.com");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '마감 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '마감 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        eventId = lastInsertId();
        productId = createSoldOutProduct("마감 모찌");
    }

    @Test
    @DisplayName("거절하면 같은 사용자·상품의 남은 대기가 모두 취소되고, 그 사용자 몫으로 보류했던 재고가 후순위에게 간다 (POL-ALC-015, 010)")
    void rejectCancelsRemainingAndFreesHeldShare() {
        Long firstA = apply(buyerA, productId, 2, "a-1");
        Long secondA = apply(buyerA, productId, 2, "a-2");
        Long waitB = apply(buyerB, productId, 2, "b-1");
        returnStock(productId, 2);
        allocationService.allocate(productId);                 // A 첫 대기에 2개 배정
        returnStock(productId, 2);
        allocationService.allocate(productId);                 // A 둘째 대기 몫 2개 보류, B는 못 받음
        Long allocationA = allocationIdOf(firstA);
        assertThat(remaining(waitB)).isEqualTo(2);

        allocationService.reject(buyerA, allocationA);

        assertThat(waitlistStatus(firstA)).isEqualTo("CANCELLED");
        assertThat(waitlistStatus(secondA)).isEqualTo("CANCELLED");
        assertQuota(buyerA, productId, 0, 0);
        assertInventory(productId, 0, 0, TOTAL_STOCK - 4, 4);

        AllocationResult next = allocationService.allocate(productId);   // 실제로는 커밋 후 리스너가 실행

        assertThat(next).isEqualTo(new AllocationResult(2, 1, 0, 2));    // B 2개, 남은 2개는 받을 대기가 없어 반환
        assertThat(remaining(waitB)).isZero();
        assertInventory(productId, 2, 2, TOTAL_STOCK - 4, 0);
    }

    @Test
    @DisplayName("만료도 거절과 같이 남은 대기를 취소한다")
    void expireCancelsRemaining() {
        Long firstA = apply(buyerA, productId, 2, "a-1");
        Long secondA = apply(buyerA, productId, 1, "a-2");
        returnStock(productId, 2);
        allocationService.allocate(productId);
        Long allocationA = allocationIdOf(firstA);
        makeOverdue(allocationA);

        assertThat(allocationService.expire(allocationA)).isTrue();

        assertThat(waitlistStatus(secondA)).isEqualTo("CANCELLED");
        assertQuota(buyerA, productId, 0, 0);
    }

    @Test
    @DisplayName("거절해도 이미 확정한 배정과 다른 상품의 대기는 그대로다 (POL-ALC-017, 018)")
    void confirmedAndOtherProductsAreProtected() {
        Long otherProductId = createSoldOutProduct("다른 모찌");
        Long otherWait = apply(buyerA, otherProductId, 2, "other");
        Long waitA = apply(buyerA, productId, 3, "a-1");
        returnStock(productId, 2);
        allocationService.allocate(productId);
        Long confirmed = allocationIdOf(waitA);
        allocationService.confirm(buyerA, confirmed);          // 2개 확정 (주문 생성은 mock)
        returnStock(productId, 1);
        allocationService.allocate(productId);                 // 남은 1개 배정
        Long second = jdbcTemplate.queryForObject(
                "SELECT allocation_id FROM stock_allocations WHERE waitlist_id = ? AND status = 'RESERVED'",
                Long.class, waitA);

        allocationService.reject(buyerA, second);

        assertThat(allocationStatus(confirmed)).isEqualTo("CONFIRMED");
        assertThat(waitlistStatus(otherWait)).isEqualTo("ACTIVE");
        assertThat(remaining(otherWait)).isEqualTo(2);
        assertQuota(buyerA, otherProductId, 2, 0);
    }

    @Test
    @DisplayName("같은 사용자·상품에 다른 RESERVED 배정이 있으면 정합성 오류로 거절을 막는다 (POL-ALC-016)")
    void otherReservedAllocationIsIntegrityError() {
        Long firstA = apply(buyerA, productId, 2, "a-1");
        Long secondA = apply(buyerA, productId, 1, "a-2");
        returnStock(productId, 2);
        allocationService.allocate(productId);
        Long allocationA = allocationIdOf(firstA);
        // 정상 흐름에서는 생길 수 없는 상태를 직접 만든다
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO stock_allocations (waitlist_id, quantity, status, allocated_at, expires_at)
                VALUES (?, 1, 'RESERVED', ?, ?)""", secondA, now, now.plusHours(3));

        assertThatThrownBy(() -> allocationService.reject(buyerA, allocationA))
                .isInstanceOf(IllegalStateException.class);
        assertThat(allocationStatus(allocationA)).isEqualTo("RESERVED");
        assertThat(waitlistStatus(secondA)).isEqualTo("ACTIVE");
    }

    @Test
    @DisplayName("판매가 끝나도 재배정 마감 전이면 계속 배정한다 (POL-END-004, 005)")
    void allocateAfterSaleEndBeforeDeadline() {
        Long waitA = apply(buyerA, productId, 2, "a-1");
        LocalDateTime now = LocalDateTime.now(clock);
        updateEvent(now.minusDays(3), now.minusMinutes(1), now.minusMinutes(1), now.plusDays(1));
        returnStock(productId, 2);

        assertThat(allocationService.allocate(productId).allocationCount()).isEqualTo(1);
        assertThat(remaining(waitA)).isZero();
    }

    @Test
    @DisplayName("마감 스케줄러: 미배정 대기는 CLOSED + 한도 반환, 보류 재고는 판매 가능, 미확정 배정은 만료 시각까지 유지 (POL-END-007~009)")
    void closeSchedulerAfterDeadline() {
        Long waitB = apply(buyerB, productId, 2, "b-1");
        Long waitA = apply(buyerA, productId, 2, "a-1");
        returnStock(productId, 2);
        allocationService.allocate(productId);                 // B 배정 (RESERVED)
        Long allocationB = allocationIdOf(waitB);
        LocalDateTime now = LocalDateTime.now(clock);
        updateEvent(now.minusDays(3), now.minusDays(2), now.minusDays(2), now.minusMinutes(1));
        returnStock(productId, 1);                             // 마감 후 들어온 보류 재고

        closeScheduler.closeExpiredProducts();

        assertThat(waitlistStatus(waitA)).isEqualTo("CLOSED");
        assertQuota(buyerA, productId, 0, 0);
        assertThat(allocationStatus(allocationB)).isEqualTo("RESERVED");
        assertThat(waitlistStatus(waitB)).isEqualTo("ACTIVE");
        assertInventory(productId, 1, 2, TOTAL_STOCK - 3, 0);

        // 마감 후 만료된 배정의 재고는 다음 대기자에게 가지 않고 판매 가능 재고가 된다
        makeOverdue(allocationB);
        allocationService.expire(allocationB);
        assertThat(allocationService.allocate(productId)).isEqualTo(AllocationResult.releasedOnly(2));
        assertInventory(productId, 3, 0, TOTAL_STOCK - 3, 0);
        assertThat(waitlistStatus(waitB)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("마감 전이면 마감 처리를 하지 않는다")
    void noCloseBeforeDeadline() {
        Long waitA = apply(buyerA, productId, 2, "a-1");

        assertThat(allocationService.close(productId)).isFalse();
        assertThat(waitlistStatus(waitA)).isEqualTo("ACTIVE");
    }

    // ---- 도구 ----

    private Long createSoldOutProduct(String name) {
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, ?, 3000, 5)",
                eventId, name);
        Long id = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, 0, 0, ?, 0)""", id, TOTAL_STOCK, TOTAL_STOCK);
        return id;
    }

    private void updateEvent(LocalDateTime startAt, LocalDateTime endAt, LocalDateTime cancelDeadlineAt,
                             LocalDateTime allocationEndAt) {
        jdbcTemplate.update("""
                UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ?
                WHERE event_id = ?""", startAt, endAt, cancelDeadlineAt, allocationEndAt, eventId);
    }

    private Long apply(Long userId, Long productId, int quantity, String key) {
        return waitlistService.apply(userId, new WaitlistApplyRequest(productId, quantity), key).waitlist().waitlistId();
    }

    private void returnStock(Long productId, int quantity) {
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
                "SELECT MIN(allocation_id) FROM stock_allocations WHERE waitlist_id = ?", Long.class, waitlistId);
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

    private void assertInventory(Long productId, int available, int hold, int confirmed, int pending) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT total_stock, available_stock, hold_stock, confirmed_stock, pending_stock FROM inventories WHERE product_id = ?",
                productId);
        assertThat(row.get("available_stock")).isEqualTo(available);
        assertThat(row.get("hold_stock")).isEqualTo(hold);
        assertThat(row.get("confirmed_stock")).isEqualTo(confirmed);
        assertThat(row.get("pending_stock")).isEqualTo(pending);
        assertThat(row.get("total_stock")).isEqualTo(available + hold + confirmed + pending);
    }

    private void assertQuota(Long userId, Long productId, int waiting, int held) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT waiting_quantity, held_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
                productId, userId);
        assertThat(row.get("waiting_quantity")).isEqualTo(waiting);
        assertThat(row.get("held_quantity")).isEqualTo(held);
    }

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "마감", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
