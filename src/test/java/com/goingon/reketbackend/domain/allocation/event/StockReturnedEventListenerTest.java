package com.goingon.reketbackend.domain.allocation.event;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.inventory.event.StockReturnedEvent;
import com.goingon.reketbackend.domain.user.entity.User;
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
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 재고 반환 이벤트 → 커밋 후 배정 (5.5.1).
 * AFTER_COMMIT 리스너라 실제로 커밋해야 하므로 @Transactional 롤백을 쓰지 않고, 전용 데이터를 만들고 끝나면 지운다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class StockReturnedEventListenerTest {

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private final List<Long> userIds = new ArrayList<>();
    private Long storeId;
    private Long eventId;
    private Long productId;
    private Long buyerId;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Long sellerId = createUser("listener-seller-" + suffix);
        buyerId = createUser("listener-buyer-" + suffix);

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        storeId = insertAndGetId("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '리스너 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        LocalDateTime now = LocalDateTime.now(clock);
        eventId = insertAndGetId("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '리스너 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        productId = insertAndGetId(
                "INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '리스너 모찌', 3000, 5)", eventId);
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, 10, 0, 0, 10, 0)""", productId);
        transactionTemplate.executeWithoutResult(status ->
                waitlistService.apply(buyerId, new WaitlistApplyRequest(productId, 2), "listener"));
    }

    @AfterEach
    void tearDown() {
        // 재고 이력이 배정을 참조하므로(fk_histories_allocation) 이력부터 지운다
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
        jdbcTemplate.update("DELETE FROM sale_events WHERE event_id = ?", eventId);
        jdbcTemplate.update("DELETE FROM stores WHERE store_id = ?", storeId);
        for (Long userId : userIds) {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
        }
    }

    @Test
    @DisplayName("재고를 보류로 옮긴 트랜잭션이 커밋되면 새 트랜잭션에서 대기자에게 배정한다")
    void allocateAfterCommit() {
        transactionTemplate.executeWithoutResult(status -> {
            returnStock(2);
            publisher.publishEvent(new StockReturnedEvent(productId));
            // 커밋 전이라 아직 배정되지 않았다
            assertThat(allocationCount()).isZero();
        });

        assertThat(allocationCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT pending_stock FROM inventories WHERE product_id = ?", Integer.class, productId)).isZero();
    }

    @Test
    @DisplayName("재고를 옮긴 트랜잭션이 롤백되면 배정하지 않는다")
    void noAllocationWhenRolledBack() {
        transactionTemplate.executeWithoutResult(status -> {
            returnStock(2);
            publisher.publishEvent(new StockReturnedEvent(productId));
            status.setRollbackOnly();
        });

        assertThat(allocationCount()).isZero();
    }

    @Test
    @DisplayName("배정이 실패해도 이미 커밋된 쪽(주문 취소 등)으로 예외를 던지지 않는다")
    void allocationFailureDoesNotPropagate() {
        Long missingProductId = Long.MAX_VALUE;   // 재고 행 없음 → INVENTORY_NOT_FOUND

        assertThatCode(() -> transactionTemplate.executeWithoutResult(status ->
                publisher.publishEvent(new StockReturnedEvent(missingProductId))))
                .doesNotThrowAnyException();
    }

    // ---- 도구 ----

    private void returnStock(int quantity) {
        jdbcTemplate.update("""
                UPDATE inventories SET confirmed_stock = confirmed_stock - ?, pending_stock = pending_stock + ?
                WHERE product_id = ?""", quantity, quantity, productId);
    }

    private Integer allocationCount() {
        return jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ?""", Integer.class, productId);
    }

    private Long createUser(String prefix) {
        User user = User.create(prefix + "@reket.com", "{bcrypt}hashed", "리스너", "010-0000-0000");
        userMapper.insert(user);
        userIds.add(user.getUserId());
        return user.getUserId();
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
