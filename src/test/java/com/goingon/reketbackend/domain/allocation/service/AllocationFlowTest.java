package com.goingon.reketbackend.domain.allocation.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.scheduler.PendingAllocationScheduler;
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
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 배정 엔진을 A의 실제 재고·한도 구현과 함께 실행한다. (mock 없음)
 * 대기는 실제 대기 신청 API 서비스로 만들고, 주문 취소로 재고가 돌아온 상황은 confirmed → pending으로 옮겨 흉내 낸다.
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class AllocationFlowTest {

    private static final int PURCHASE_LIMIT = 5;
    private static final int TOTAL_STOCK = 10;

    @Autowired
    private AllocationService allocationService;

    @Autowired
    private PendingAllocationScheduler scheduler;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private Long buyerA;
    private Long buyerB;
    private Long eventId;
    private Long productId;

    @BeforeEach
    void setUp() {
        buyerA = createUser("alloc-a@reket.com");
        buyerB = createUser("alloc-b@reket.com");
        Long sellerId = createUser("alloc-seller@reket.com");

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '배정 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        Long storeId = lastInsertId();
        // 판매 중인 이벤트 (현재 시각 기준)
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '배정 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '배정 모찌', 3000, ?)",
                eventId, PURCHASE_LIMIT);
        productId = lastInsertId();
        // 전량 판매 확정된 품절 상태
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, 0, 0, ?, 0)""", productId, TOTAL_STOCK, TOTAL_STOCK);
    }

    // ---- 시나리오 ----

    @Test
    @DisplayName("보류 재고를 순번대로 배정하고, 부족하면 뒤 대기를 부분 배정한다. 재고·한도·대기·이력이 함께 바뀐다")
    void allocateInQueueOrderWithPartial() {
        Long waitA = apply(buyerA, 3, "a-1");
        Long waitB = apply(buyerB, 3, "b-1");
        returnStock(5);

        AllocationResult result = allocationService.allocate(productId);

        assertThat(result).isEqualTo(new AllocationResult(5, 2, 0, 0));
        assertInventory(0, 5, TOTAL_STOCK - 5, 0);
        assertQuota(buyerA, 0, 3);
        assertQuota(buyerB, 1, 2);
        assertThat(remaining(waitA)).isZero();
        assertThat(remaining(waitB)).isEqualTo(1);   // 남은 1개는 같은 순번으로 계속 대기

        List<Map<String, Object>> allocations = allocations();
        assertThat(allocations).hasSize(2);
        assertThat(allocations).extracting(row -> row.get("status")).containsOnly("RESERVED");
        assertThat(allocations).extracting(row -> row.get("quantity")).containsExactly(3, 2);
        for (Map<String, Object> row : allocations) {
            LocalDateTime allocatedAt = (LocalDateTime) row.get("allocated_at");
            LocalDateTime expiresAt = (LocalDateTime) row.get("expires_at");
            assertThat(Duration.between(allocatedAt, expiresAt)).isEqualTo(Duration.ofHours(3));
        }
        assertThat(historyCount("ALLOCATION_RESERVED")).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_histories WHERE product_id = ? AND movement_key LIKE 'ALLOC_HOLD:%'",
                Integer.class, productId)).isEqualTo(2);
    }

    @Test
    @DisplayName("미확정 배정이 있는 사용자의 다음 대기 몫은 보류되고, 뒤 순번은 나머지만 받는다 (POL-ALC-009~011)")
    void holdShareForUserWithReservedAllocation() {
        Long firstA = apply(buyerA, 2, "a-1");
        Long secondA = apply(buyerA, 2, "a-2");
        Long waitB = apply(buyerB, 2, "b-1");

        returnStock(2);
        allocationService.allocate(productId);          // A의 첫 대기에 2개 배정 (RESERVED)
        returnStock(3);
        AllocationResult second = allocationService.allocate(productId);

        assertThat(second).isEqualTo(new AllocationResult(1, 1, 2, 0));
        assertThat(remaining(firstA)).isZero();
        assertThat(remaining(secondA)).isEqualTo(2);    // 보류: 배정되지 않고 순번 유지
        assertThat(remaining(waitB)).isEqualTo(1);      // 보류분 2개는 못 가져감
        assertInventory(0, 3, TOTAL_STOCK - 5, 2);      // 보류분 2개는 pending에 남는다
        assertQuota(buyerA, 2, 2);
        assertQuota(buyerB, 1, 1);
    }

    @Test
    @DisplayName("대기자가 없으면 보류 재고를 판매 가능 재고로 반환한다 (POL-ALC-020)")
    void releaseWhenNoWaiters() {
        returnStock(3);

        AllocationResult result = allocationService.allocate(productId);

        assertThat(result).isEqualTo(AllocationResult.releasedOnly(3));
        assertInventory(3, 0, TOTAL_STOCK - 3, 0);
        assertThat(historyCount("PENDING_RELEASED")).isEqualTo(1);
        assertThat(allocations()).isEmpty();
    }

    @Test
    @DisplayName("재배정 마감이 지나면 배정하지 않고 마감 처리한다: 보류 재고 반환, 미배정 대기 CLOSED + 대기 한도 반환 (POL-END-006, 008, 009)")
    void releaseAfterAllocationDeadline() {
        Long waitA = apply(buyerA, 2, "a-1");
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ?
                WHERE event_id = ?""",
                now.minusDays(3), now.minusDays(2), now.minusDays(2), now.minusMinutes(1), eventId);
        returnStock(2);

        AllocationResult result = allocationService.allocate(productId);

        assertThat(result).isEqualTo(AllocationResult.releasedOnly(2));
        assertInventory(2, 0, TOTAL_STOCK - 2, 0);
        assertThat(remaining(waitA)).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM waitlists WHERE waitlist_id = ?", String.class, waitA)).isEqualTo("CLOSED");
        assertQuota(buyerA, 0, 0);
        assertThat(allocations()).isEmpty();
    }

    @Test
    @DisplayName("보완 스케줄러는 보류 재고가 남은 상품을 찾아 배정한다 (5.5.1 보완)")
    void schedulerAllocatesPendingProducts() {
        apply(buyerA, 2, "a-1");
        returnStock(2);

        scheduler.allocatePendingStock();

        assertInventory(0, 2, TOTAL_STOCK - 2, 0);
        assertThat(allocations()).hasSize(1);
    }

    @Test
    @DisplayName("배정마다 배정받은 사용자에게 상품명·수량·확정 기한 알림이 저장된다 (NOTI-001, POL-ALC-007)")
    void savesNotificationPerAllocation() {
        apply(buyerA, 3, "a-1");
        apply(buyerB, 3, "b-1");
        returnStock(5);

        allocationService.allocate(productId);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT n.user_id, n.allocation_id, n.type, n.title, n.content, n.target_url, n.read_at,
                       n.created_at, a.quantity, a.allocated_at, a.expires_at
                FROM notifications n
                JOIN stock_allocations a ON a.allocation_id = n.allocation_id
                JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ?
                ORDER BY n.notification_id""", productId);
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(row -> row.get("user_id")).containsExactly(buyerA, buyerB);
        for (Map<String, Object> row : rows) {
            LocalDateTime expiresAt = (LocalDateTime) row.get("expires_at");
            String deadline = expiresAt.format(DateTimeFormatter.ofPattern("M월 d일 HH:mm"));
            assertThat(row.get("type")).isEqualTo("ALLOCATION_RESERVED");
            assertThat(row.get("title")).isEqualTo("대기하던 상품이 배정되었어요");
            assertThat(row.get("content")).isEqualTo(
                    "배정 모찌 %d개가 배정되었어요. %s까지 구매를 확정해 주세요.".formatted(row.get("quantity"), deadline));
            assertThat(row.get("target_url")).isEqualTo("/mypage");
            assertThat(row.get("read_at")).isNull();
            assertThat((LocalDateTime) row.get("created_at"))
                    .isCloseTo((LocalDateTime) row.get("allocated_at"), within(1, ChronoUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("stock_allocations.status는 정해진 5개 값만 저장된다 (ck_allocations_status)")
    void allocationStatusCheckConstraint() {
        Long waitA = apply(buyerA, 1, "a-1");
        LocalDateTime now = LocalDateTime.now(clock);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO stock_allocations (waitlist_id, quantity, status, allocated_at, expires_at)
                VALUES (?, 1, 'DONE', ?, ?)""", waitA, now, now.plusHours(3)))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_allocations_status");
    }

    // ---- 도구 ----

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "배정", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private Long apply(Long userId, int quantity, String key) {
        return waitlistService.apply(userId, new WaitlistApplyRequest(productId, quantity), key)
                .waitlist().waitlistId();
    }

    /** 주문 취소·만료로 확정 재고가 보류 재고로 돌아온 상황 (총재고 보존) */
    private void returnStock(int quantity) {
        jdbcTemplate.update("""
                UPDATE inventories SET confirmed_stock = confirmed_stock - ?, pending_stock = pending_stock + ?
                WHERE product_id = ?""", quantity, quantity, productId);
    }

    private void assertInventory(int available, int hold, int confirmed, int pending) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT total_stock, available_stock, hold_stock, confirmed_stock, pending_stock FROM inventories WHERE product_id = ?",
                productId);
        assertThat(row.get("available_stock")).isEqualTo(available);
        assertThat(row.get("hold_stock")).isEqualTo(hold);
        assertThat(row.get("confirmed_stock")).isEqualTo(confirmed);
        assertThat(row.get("pending_stock")).isEqualTo(pending);
        assertThat(row.get("total_stock")).isEqualTo(available + hold + confirmed + pending);   // 재고 보존식
    }

    private void assertQuota(Long userId, int waiting, int held) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT waiting_quantity, held_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
                productId, userId);
        assertThat(row.get("waiting_quantity")).isEqualTo(waiting);
        assertThat(row.get("held_quantity")).isEqualTo(held);
    }

    private Integer remaining(Long waitlistId) {
        return jdbcTemplate.queryForObject(
                "SELECT remaining_quantity FROM waitlists WHERE waitlist_id = ?", Integer.class, waitlistId);
    }

    private List<Map<String, Object>> allocations() {
        return jdbcTemplate.queryForList("""
                SELECT a.* FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ? ORDER BY a.allocation_id""", productId);
    }

    private Integer historyCount(String eventType) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM inventory_histories WHERE product_id = ? AND event_type = ?",
                Integer.class, productId, eventType);
    }
}
