package com.goingon.reketbackend.domain.allocation.support;

import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 커밋되는 테스트(동시성·리스너)용 데이터. @Transactional 롤백을 쓸 수 없으므로 만든 것을 기억했다가 cleanUp()으로 지운다.
 * 판매 중인 이벤트 하나와 품절 상품(전량 판매 확정)을 만든다.
 */
public class CommittedAllocationFixture {

    public static final int TOTAL_STOCK = 20;
    public static final int PURCHASE_LIMIT = 5;

    private final JdbcTemplate jdbcTemplate;
    private final UserMapper userMapper;
    private final Clock clock;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> productIds = new ArrayList<>();
    private Long storeId;
    private Long eventId;

    public CommittedAllocationFixture(JdbcTemplate jdbcTemplate, UserMapper userMapper, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.userMapper = userMapper;
        this.clock = clock;
    }

    /** 판매 중인 이벤트와 품절 상품 하나를 만들고 상품 ID를 돌려준다 */
    public Long setUpSoldOutProduct() {
        Long sellerId = createUser("seller");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        storeId = insertAndGetId("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '동시성 배정 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        LocalDateTime now = LocalDateTime.now(clock);
        eventId = insertAndGetId("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '동시성 배정 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        Long productId = insertAndGetId(
                "INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '동시성 모찌', 3000, ?)",
                eventId, PURCHASE_LIMIT);
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, 0, 0, ?, 0)""", productId, TOTAL_STOCK, TOTAL_STOCK);
        productIds.add(productId);
        return productId;
    }

    public Long createUser(String prefix) {
        User user = User.create(prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com",
                "{bcrypt}hashed", "동시성", "010-0000-0000");
        userMapper.insert(user);
        userIds.add(user.getUserId());
        return user.getUserId();
    }

    /** 주문 취소·만료로 확정 재고가 보류 재고로 돌아온 상황 (총재고 보존) */
    public void returnStock(Long productId, int quantity) {
        jdbcTemplate.update("""
                UPDATE inventories SET confirmed_stock = confirmed_stock - ?, pending_stock = pending_stock + ?
                WHERE product_id = ?""", quantity, quantity, productId);
    }

    public void makeOverdue(Long allocationId) {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("UPDATE stock_allocations SET allocated_at = ?, expires_at = ? WHERE allocation_id = ?",
                now.minusHours(4), now.minusHours(1), allocationId);
    }

    public Long allocationIdOf(Long waitlistId) {
        return jdbcTemplate.queryForObject(
                "SELECT MIN(allocation_id) FROM stock_allocations WHERE waitlist_id = ?", Long.class, waitlistId);
    }

    public String allocationStatus(Long allocationId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM stock_allocations WHERE allocation_id = ?", String.class, allocationId);
    }

    public String waitlistStatus(Long waitlistId) {
        return jdbcTemplate.queryForObject("SELECT status FROM waitlists WHERE waitlist_id = ?", String.class, waitlistId);
    }

    public Integer remaining(Long waitlistId) {
        return jdbcTemplate.queryForObject(
                "SELECT remaining_quantity FROM waitlists WHERE waitlist_id = ?", Integer.class, waitlistId);
    }

    public Map<String, Object> inventory(Long productId) {
        return jdbcTemplate.queryForMap(
                "SELECT total_stock, available_stock, hold_stock, confirmed_stock, pending_stock FROM inventories WHERE product_id = ?",
                productId);
    }

    /**
     * 재고·한도·대기·배정 사이의 불변식 (NFR-001~007).
     * - 재고 보존식, 음수 없음
     * - hold = RESERVED 배정 수량 합 (주문 생성이 mock이면 CONFIRMED도 hold에 남으므로 confirmedStillHeld로 포함)
     * - 사용자별 대기 한도 = 진행 중 대기의 미배정 합, 확보 한도 = RESERVED 배정 합
     * - 같은 사용자·상품에 RESERVED 배정은 최대 1건 (POL-ALC-009)
     * - 대기마다 미배정 + 유효 배정(RESERVED·CONFIRMED) ≤ 신청 수량 (중복 배정 없음, NFR-007)
     */
    public void assertInvariants(Long productId, boolean confirmedStillHeld) {
        Map<String, Object> inventory = inventory(productId);
        int total = (Integer) inventory.get("total_stock");
        int available = (Integer) inventory.get("available_stock");
        int hold = (Integer) inventory.get("hold_stock");
        int confirmed = (Integer) inventory.get("confirmed_stock");
        int pending = (Integer) inventory.get("pending_stock");
        assertThat(total).isEqualTo(available + hold + confirmed + pending);
        assertThat(List.of(available, hold, confirmed, pending)).allMatch(value -> value >= 0);

        String heldStatuses = confirmedStillHeld ? "('RESERVED', 'CONFIRMED')" : "('RESERVED')";
        Integer allocatedHold = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(a.quantity), 0) FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ? AND a.status IN """ + heldStatuses, Integer.class, productId);
        assertThat(hold).isEqualTo(allocatedHold);

        List<Map<String, Object>> quotas = jdbcTemplate.queryForList(
                "SELECT user_id, waiting_quantity, held_quantity FROM user_product_quotas WHERE product_id = ?", productId);
        for (Map<String, Object> quota : quotas) {
            Long userId = ((Number) quota.get("user_id")).longValue();
            Integer waiting = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(remaining_quantity), 0) FROM waitlists
                    WHERE product_id = ? AND user_id = ? AND status = 'ACTIVE'""", Integer.class, productId, userId);
            Integer reserved = jdbcTemplate.queryForObject("""
                    SELECT COALESCE(SUM(a.quantity), 0) FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                    WHERE w.product_id = ? AND w.user_id = ? AND a.status IN """ + heldStatuses,
                    Integer.class, productId, userId);
            assertThat(quota.get("waiting_quantity")).as("user %d waiting", userId).isEqualTo(waiting);
            assertThat(quota.get("held_quantity")).as("user %d held", userId).isEqualTo(reserved);
        }

        Integer usersWithMultipleReserved = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM (
                    SELECT w.user_id FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                    WHERE w.product_id = ? AND a.status = 'RESERVED'
                    GROUP BY w.user_id HAVING COUNT(*) > 1) t""", Integer.class, productId);
        assertThat(usersWithMultipleReserved).isZero();

        Integer overAllocated = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM waitlists w
                WHERE w.product_id = ?
                AND w.remaining_quantity + (
                    SELECT COALESCE(SUM(a.quantity), 0) FROM stock_allocations a
                    WHERE a.waitlist_id = w.waitlist_id AND a.status IN ('RESERVED', 'CONFIRMED')
                ) > w.requested_quantity""", Integer.class, productId);
        assertThat(overAllocated).isZero();
    }

    public void cleanUp() {
        for (Long productId : productIds) {
            jdbcTemplate.update("DELETE FROM inventory_histories WHERE product_id = ?", productId);
            // 알림이 배정을 참조하므로(fk_notifications_allocation) 배정보다 먼저 지운다
            jdbcTemplate.update("""
                    DELETE n FROM notifications n
                    JOIN stock_allocations a ON a.allocation_id = n.allocation_id
                    JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                    WHERE w.product_id = ?""", productId);
            jdbcTemplate.update("""
                    DELETE a FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                    WHERE w.product_id = ?""", productId);
            jdbcTemplate.update("DELETE FROM waitlists WHERE product_id = ?", productId);
            jdbcTemplate.update("DELETE FROM user_product_quotas WHERE product_id = ?", productId);
            jdbcTemplate.update("DELETE FROM inventories WHERE product_id = ?", productId);
            jdbcTemplate.update("DELETE FROM products WHERE product_id = ?", productId);
        }
        if (eventId != null) {
            jdbcTemplate.update("DELETE FROM sale_events WHERE event_id = ?", eventId);
        }
        if (storeId != null) {
            jdbcTemplate.update("DELETE FROM stores WHERE store_id = ?", storeId);
        }
        for (Long userId : userIds) {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
        }
    }

    /** 트랜잭션 밖이라 LAST_INSERT_ID()는 다른 커넥션에서 실행될 수 있다. 같은 문장의 생성 키를 받는다. */
    private Long insertAndGetId(String sql, Object... args) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        }, keyHolder);
        return keyHolder.getKey().longValue();
    }
}
