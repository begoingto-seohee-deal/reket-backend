package com.goingon.reketbackend.domain.notification.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.notification.service.NotificationService.AllocationReservedNotice;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 알림은 호출한 트랜잭션(배정)에 참여해서만 저장된다. 커밋·롤백 결과를 보려고 @Transactional 롤백을 쓰지 않는다.
 * 배정 행 없이 트랜잭션 경계만 확인하므로 allocation_id는 비운다(NULL 허용 컬럼).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class NotificationServiceTransactionTest {

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long userId;

    @BeforeEach
    void setUp() {
        User user = User.create("noti-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com",
                "{bcrypt}hashed", "알림", "010-0000-0000");
        userMapper.insert(user);
        userId = user.getUserId();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM notifications WHERE user_id = ?", userId);
        jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
    }

    @Test
    @DisplayName("트랜잭션 밖에서 호출하면 저장하지 않고 예외가 난다 (배정 트랜잭션 참여 강제)")
    void requiresTransaction() {
        assertThatThrownBy(() -> notificationService.createAllocationReserved(notice()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("호출한 트랜잭션이 롤백되면 알림도 남지 않는다")
    void rolledBackWithCaller() {
        transactionTemplate.executeWithoutResult(status -> {
            notificationService.createAllocationReserved(notice());
            status.setRollbackOnly();
        });

        assertThat(count()).isZero();
    }

    @Test
    @DisplayName("호출한 트랜잭션이 커밋되면 알림이 저장된다")
    void committedWithCaller() {
        transactionTemplate.executeWithoutResult(status -> notificationService.createAllocationReserved(notice()));

        assertThat(count()).isEqualTo(1);
    }

    private AllocationReservedNotice notice() {
        return new AllocationReservedNotice(userId, null, "딸기 모찌", 1, LocalDateTime.of(2026, 12, 23, 12, 0));
    }

    private int count() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE user_id = ?", Integer.class, userId);
    }
}
