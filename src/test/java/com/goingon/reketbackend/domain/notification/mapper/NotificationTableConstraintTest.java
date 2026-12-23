package com.goingon.reketbackend.domain.notification.mapper;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * notifications 테이블 제약 (5.6.5, #66). 같은 배정·같은 종류 알림은 DB가 한 건만 허용한다.
 * 알림 코드와 무관하게 스키마만 검증하려고 SQL로 직접 넣는다. 각 테스트는 끝나면 롤백된다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class NotificationTableConstraintTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 10, 0);

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long userId;
    private Long allocationId;

    @BeforeEach
    void setUp() {
        userId = createUser("noti-schema-buyer@reket.com");
        Long sellerId = createUser("noti-schema-seller@reket.com");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '알림 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        Long storeId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '알림 이벤트', ?, ?, ?, ?)""",
                storeId, NOW.minusDays(1), NOW.plusDays(9), NOW.plusDays(9), NOW.plusDays(14));
        Long eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '알림 모찌', 3000, 5)",
                eventId);
        Long productId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO waitlists (user_id, product_id, queue_sequence, requested_quantity, remaining_quantity, idempotency_key)
                VALUES (?, ?, 1, 1, 0, 'noti-schema')""", userId, productId);
        Long waitlistId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO stock_allocations (waitlist_id, quantity, status, allocated_at, expires_at)
                VALUES (?, 1, 'RESERVED', ?, ?)""", waitlistId, NOW, NOW.plusHours(3));
        allocationId = lastInsertId();
    }

    @Test
    @DisplayName("같은 배정에 같은 종류 알림을 두 번 넣으면 uk_notifications_allocation_type 위반이다")
    void duplicateAllocationNotificationRejected() {
        insertNotification(allocationId, "ALLOCATION_RESERVED");

        assertThatThrownBy(() -> insertNotification(allocationId, "ALLOCATION_RESERVED"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uk_notifications_allocation_type");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 배정이라도 종류가 다르면 저장된다 (예: 배정 알림과 만료 알림)")
    void differentTypeAllowed() {
        insertNotification(allocationId, "ALLOCATION_RESERVED");

        assertThatCode(() -> insertNotification(allocationId, "ALLOCATION_EXPIRED")).doesNotThrowAnyException();
        assertThat(count()).isEqualTo(2);
    }

    @Test
    @DisplayName("배정과 무관한 알림(allocation_id NULL)은 같은 종류여도 여러 건 저장된다")
    void nullAllocationNotRestricted() {
        insertNotification(null, "ORDER_CONFIRMED");

        assertThatCode(() -> insertNotification(null, "ORDER_CONFIRMED")).doesNotThrowAnyException();
        assertThat(count()).isEqualTo(2);
    }

    // ---- 도구 ----

    private Long createUser(String email) {
        User user = User.create(email, "{bcrypt}hashed", "알림", "010-0000-0000");
        userMapper.insert(user);
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void insertNotification(Long allocationId, String type) {
        jdbcTemplate.update("""
                INSERT INTO notifications (user_id, allocation_id, type, title, content, created_at)
                VALUES (?, ?, ?, '제목', '내용', ?)""", userId, allocationId, type, NOW);
    }

    private int count() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ?", Integer.class, userId);
    }
}
