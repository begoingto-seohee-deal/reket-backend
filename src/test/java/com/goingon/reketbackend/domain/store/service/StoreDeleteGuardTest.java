package com.goingon.reketbackend.domain.store.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.domain.store.exception.StoreErrorCode;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 진행 중·예정 이벤트가 있는 상점 삭제 막기 (#65). 실제 DB로 커밋까지 확인한다.
 * <p>
 * 동시성: 이벤트 등록은 상점을 공유 잠금(validateOwner)으로, 상점 삭제는 배타 잠금으로 읽어 서로 줄을 선다.
 * 한쪽 트랜잭션을 커밋 직전에 멈춰 두고, 다른 쪽이 기다리는지와 풀린 뒤 결과를 본다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class StoreDeleteGuardTest {

    @Autowired
    private StoreService storeService;

    @Autowired
    private EventService eventService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private Clock clock;

    private Long sellerId;
    private Long storeId;

    @BeforeEach
    void setUp() {
        User seller = User.create("guard-" + UUID.randomUUID().toString().substring(0, 8) + "@reket.com",
                "{bcrypt}hashed", "판매자", "010-0000-0000");
        userMapper.insert(seller);
        sellerId = seller.getUserId();
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '삭제 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        storeId = jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM sale_events WHERE store_id = ?", storeId);
        jdbcTemplate.update("DELETE FROM stores WHERE store_id = ?", storeId);
        jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", sellerId);
    }

    @Test
    @DisplayName("재배정 마감 전 이벤트(판매 종료 후 포함)가 있으면 409 STORE_HAS_OPEN_EVENTS이고 상점은 그대로다")
    void openEventBlocksDelete() {
        LocalDateTime now = LocalDateTime.now(clock);
        // 판매는 끝났지만 재배정 마감 전
        insertEvent(now.minusDays(3), now.minusDays(1), now.minusDays(1), now.plusDays(1));

        assertThatThrownBy(() -> storeService.delete(sellerId, storeId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(StoreErrorCode.STORE_HAS_OPEN_EVENTS);
        assertThat(isDeleted()).isFalse();
    }

    @Test
    @DisplayName("재배정 마감이 지났어도 3시간 10분 안이면 409 (마감 직전 배정을 아직 확정할 수 있음, POL-END-007)")
    void allocationGraceBlocksDelete() {
        LocalDateTime now = LocalDateTime.now(clock);
        insertEvent(now.minusDays(3), now.minusDays(2), now.minusDays(2), now.minusHours(1));   // 마감 1시간 지남

        assertThatThrownBy(() -> storeService.delete(sellerId, storeId))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(StoreErrorCode.STORE_HAS_OPEN_EVENTS);
        assertThat(isDeleted()).isFalse();
    }

    @Test
    @DisplayName("모든 이벤트가 재배정 마감 + 3시간 10분을 지났거나 삭제됐으면 상점을 삭제한다")
    void finishedEventsAllowDelete() {
        LocalDateTime now = LocalDateTime.now(clock);
        insertEvent(now.minusDays(5), now.minusDays(4), now.minusDays(4), now.minusHours(3).minusMinutes(11));
        Long deletedEvent = insertEvent(now.plusDays(1), now.plusDays(2), now.plusDays(2), now.plusDays(3));
        jdbcTemplate.update("UPDATE sale_events SET is_deleted = TRUE WHERE event_id = ?", deletedEvent);

        assertThatCode(() -> storeService.delete(sellerId, storeId)).doesNotThrowAnyException();
        assertThat(isDeleted()).isTrue();
    }

    @Test
    @DisplayName("이벤트 등록이 먼저 상점을 잡고 있으면 상점 삭제는 기다렸다가 새 이벤트를 보고 409로 거절한다")
    void eventRegistrationFirstBlocksDelete() throws Exception {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> registration = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                eventService.createEvent(sellerId, eventRequest());   // 상점 공유 잠금 + 이벤트 INSERT
                registered.countDown();
                await(release);                                       // 커밋 직전에 멈춤
            }));
            assertThat(registered.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> deletion = pool.submit(() -> storeService.delete(sellerId, storeId));
            Thread.sleep(500);
            assertThat(deletion.isDone()).as("등록이 커밋될 때까지 삭제는 기다린다").isFalse();

            release.countDown();
            registration.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> deletion.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(BusinessException.class)
                    .extracting("errorCode").isEqualTo(StoreErrorCode.STORE_HAS_OPEN_EVENTS);
        }
        assertThat(isDeleted()).isFalse();
    }

    @Test
    @DisplayName("상점 삭제가 먼저 상점을 잡고 있으면 이벤트 등록은 기다렸다가 삭제된 상점이라 404로 거절한다")
    void deletionFirstBlocksEventRegistration() throws Exception {
        CountDownLatch deleted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> deletion = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                storeService.delete(sellerId, storeId);   // 상점 배타 잠금 + 소프트 삭제
                deleted.countDown();
                await(release);
            }));
            assertThat(deleted.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> registration = pool.submit(() -> eventService.createEvent(sellerId, eventRequest()));
            Thread.sleep(500);
            assertThat(registration.isDone()).as("삭제가 커밋될 때까지 등록은 기다린다").isFalse();

            release.countDown();
            deletion.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> registration.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(BusinessException.class)
                    .extracting("errorCode").isEqualTo(StoreErrorCode.STORE_NOT_FOUND);
        }
        assertThat(isDeleted()).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sale_events WHERE store_id = ?", Integer.class, storeId))
                .as("삭제된 상점 밑에 이벤트가 생기지 않는다").isZero();
    }

    // ---- 도구 ----

    private CreateEventRequest eventRequest() {
        LocalDateTime start = LocalDateTime.now(clock).plusDays(1).withNano(0);
        return new CreateEventRequest(storeId, "동시 등록 이벤트", "설명", null,
                start, start.plusHours(1), start.plusHours(2), start.plusHours(3));
    }

    private Long insertEvent(LocalDateTime startAt, LocalDateTime endAt, LocalDateTime cancelDeadlineAt,
                             LocalDateTime allocationEndAt) {
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '삭제 테스트 이벤트', ?, ?, ?, ?)""", storeId, startAt, endAt, cancelDeadlineAt, allocationEndAt);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private boolean isDeleted() {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT is_deleted FROM stores WHERE store_id = ?", Boolean.class, storeId));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
