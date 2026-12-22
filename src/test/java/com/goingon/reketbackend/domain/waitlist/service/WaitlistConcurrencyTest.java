package com.goingon.reketbackend.domain.waitlist.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.exception.WaitlistErrorCode;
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
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 대기 신청·취소·수량 감소 동시성 검증 (WBS 5.4.9, #29).
 * <p>
 * 스레드마다 서비스의 실제 트랜잭션을 커밋하고, 모든 작업이 끝난 뒤 DB 최종 상태를 확인한다. (testing-convention)
 * 재고·한도는 A의 실제 구현을 쓴다. (mock 없음)
 * 커밋된 데이터라 @Transactional 롤백이 없으므로 테스트마다 전용 상품·사용자를 만들고 끝나면 지운다.
 * DB 커넥션 풀 대기 3초 설정이라 동시 스레드 수는 풀 크기(기본 10) 이내로 둔다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class WaitlistConcurrencyTest {

    private static final int THREADS = 8;
    private static final int PURCHASE_LIMIT = 5;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private final List<Long> userIds = new ArrayList<>();
    private Long sellerId;
    private Long storeId;
    private Long eventId;
    private Long productId;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        sellerId = createUser("seller-" + suffix);

        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        storeId = insertAndGetId("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '동시성 상점', '02-123-4567', '123-45-67890')""", sellerId, categoryId);
        // 판매 중인 이벤트. 날짜를 고정하면 실행 날짜에 따라 판매 기간 검증에 걸리므로 현재 시각 기준으로 만든다
        LocalDateTime now = LocalDateTime.now(clock);
        eventId = insertAndGetId("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '동시성 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        productId = insertAndGetId(
                "INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '동시성 모찌', 3000, ?)",
                eventId, PURCHASE_LIMIT);

        // 품절 상태: 전량 판매 확정 (total = available + hold + confirmed + pending)
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, 10, 0, 0, 10, 0)""", productId);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM waitlists WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE FROM user_product_quotas WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE FROM inventory_histories WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE FROM inventories WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE FROM products WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE FROM sale_events WHERE event_id = ?", eventId);
        jdbcTemplate.update("DELETE FROM stores WHERE store_id = ?", storeId);
        for (Long userId : userIds) {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
        }
        userIds.clear();
    }

    @RepeatedTest(3)
    @DisplayName("서로 다른 사용자가 같은 상품에 동시에 신청하면 순번이 1..N으로 중복·누락 없이 발급된다")
    void differentUsersGetUniqueSequences() throws Exception {
        List<Long> buyers = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            buyers.add(createUser("buyer-" + i + "-" + UUID.randomUUID().toString().substring(0, 8)));
        }

        List<Callable<WaitlistApplyResult>> tasks = buyers.stream()
                .<Callable<WaitlistApplyResult>>map(buyer -> () ->
                        waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 1), "key-" + buyer))
                .toList();
        List<Outcome<WaitlistApplyResult>> outcomes = runConcurrently(tasks);

        assertThat(outcomes).allSatisfy(outcome -> {
            assertThat(outcome.error()).isNull();
            assertThat(outcome.value().created()).isTrue();
        });
        List<Long> sequences = jdbcTemplate.queryForList(
                "SELECT queue_sequence FROM waitlists WHERE product_id = ? ORDER BY queue_sequence", Long.class, productId);
        assertThat(sequences).containsExactlyElementsOf(LongStream.rangeClosed(1, THREADS).boxed().toList());
        assertThat(nextSequence()).isEqualTo(THREADS + 1L);
        for (Long buyer : buyers) {
            assertThat(waitingQuantity(buyer)).isEqualTo(1);
        }
    }

    @RepeatedTest(3)
    @DisplayName("같은 사용자가 같은 Idempotency-Key로 동시에 재요청하면 1건만 생성되고 한도도 한 번만 늘어난다")
    void sameKeyCreatesOnlyOnce() throws Exception {
        Long buyer = createUser("idem-" + UUID.randomUUID().toString().substring(0, 8));
        String key = "same-key";

        List<Callable<WaitlistApplyResult>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 2), key));
        }
        List<Outcome<WaitlistApplyResult>> outcomes = runConcurrently(tasks);

        assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        assertThat(outcomes.stream().filter(outcome -> outcome.value().created()).count()).isEqualTo(1);
        assertThat(outcomes.stream().map(outcome -> outcome.value().waitlist().waitlistId()).distinct().count())
                .isEqualTo(1);
        assertThat(countWaitlists()).isEqualTo(1);
        assertThat(waitingQuantity(buyer)).isEqualTo(2);
        assertThat(nextSequence()).isEqualTo(2L);
    }

    @RepeatedTest(3)
    @DisplayName("같은 사용자가 다른 키로 구매 한도 경계에서 동시에 신청하면 한도만큼만 성공하고 나머지는 PURCHASE_LIMIT_EXCEEDED")
    void purchaseLimitIsNeverExceeded() throws Exception {
        Long buyer = createUser("limit-" + UUID.randomUUID().toString().substring(0, 8));

        List<Callable<WaitlistApplyResult>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            String key = "limit-key-" + i;
            tasks.add(() -> waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 1), key));
        }
        List<Outcome<WaitlistApplyResult>> outcomes = runConcurrently(tasks);

        assertThat(outcomes.stream().filter(outcome -> outcome.error() == null).count()).isEqualTo(PURCHASE_LIMIT);
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .hasSize(THREADS - PURCHASE_LIMIT)
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error()))
                        .isEqualTo(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED));
        assertThat(countWaitlists()).isEqualTo(PURCHASE_LIMIT);
        assertThat(waitingQuantity(buyer)).isEqualTo(PURCHASE_LIMIT);
        // 실패한 요청은 순번 발급까지 가지 않으므로 순번에 빈 번호가 없다
        assertThat(nextSequence()).isEqualTo(PURCHASE_LIMIT + 1L);
    }

    @RepeatedTest(3)
    @DisplayName("같은 대기를 동시에 취소하면 1건만 성공하고 한도는 한 번만 복구된다")
    void concurrentCancelReleasesQuotaOnce() throws Exception {
        Long buyer = createUser("cancel-" + UUID.randomUUID().toString().substring(0, 8));
        // 같은 상품의 다른 대기를 하나 더 두어, 중복 복구가 일어나면 waiting_quantity가 2보다 작아지게 한다
        waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 2), "keep");
        Long waitlistId = waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 3), "to-cancel")
                .waitlist().waitlistId();

        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            tasks.add(() -> {
                waitlistService.cancel(buyer, waitlistId);
                return null;
            });
        }
        List<Outcome<Void>> outcomes = runConcurrently(tasks);

        assertThat(outcomes.stream().filter(outcome -> outcome.error() == null).count()).isEqualTo(1);
        // 진 요청은 재고 잠금 후 대기 행을 다시 읽어 이미 취소된 것을 보고 끝난다. (한도 복구 시도 전)
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .hasSize(THREADS - 1)
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error()))
                        .isEqualTo(WaitlistErrorCode.WAITLIST_NOT_ACTIVE));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM waitlists WHERE waitlist_id = ?", String.class, waitlistId)).isEqualTo("CANCELLED");
        assertThat(waitingQuantity(buyer)).isEqualTo(2);
    }

    @RepeatedTest(3)
    @DisplayName("같은 대기의 수량을 동시에 서로 다른 값으로 줄이면 최신 수량 기준으로 판단하고 한도와 미배정 수량이 항상 일치한다")
    void concurrentDecreaseKeepsQuotaConsistent() throws Exception {
        Long buyer = createUser("decrease-" + UUID.randomUUID().toString().substring(0, 8));
        Long waitlistId = waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 5), "decrease")
                .waitlist().waitlistId();

        // 4, 3, 2, 1, 4, 3, 2, 1 로 동시에 줄인다. 이미 더 작게 줄었으면 INVALID_DECREASE_QUANTITY
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            int newQuantity = 4 - (i % 4);
            tasks.add(() -> {
                waitlistService.decreaseQuantity(buyer, waitlistId, newQuantity);
                return null;
            });
        }
        List<Outcome<Void>> outcomes = runConcurrently(tasks);

        assertThat(outcomes.stream().filter(outcome -> outcome.error() == null).count()).isPositive();
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error()))
                        .isEqualTo(WaitlistErrorCode.INVALID_DECREASE_QUANTITY));
        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT remaining_quantity FROM waitlists WHERE waitlist_id = ?", Integer.class, waitlistId);
        // 1로 줄이는 요청 중 하나는 순서와 상관없이 항상 성공하므로 최종 값은 1
        assertThat(remaining).isEqualTo(1);
        assertThat(waitingQuantity(buyer)).isEqualTo(1);
    }

    @RepeatedTest(3)
    @DisplayName("같은 대기에 취소와 수량 감소가 동시에 오면 취소 1건이 성공하고, 한도는 남은 수량만큼 정확히 한 번 복구된다")
    void concurrentCancelAndDecrease() throws Exception {
        Long buyer = createUser("cross-" + UUID.randomUUID().toString().substring(0, 8));
        // 다른 대기(2)를 두어, 한도를 중복 복구하면 waiting_quantity가 2보다 작아지게 한다
        waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 2), "keep");
        Long waitlistId = waitlistService.apply(buyer, new WaitlistApplyRequest(productId, 3), "cross")
                .waitlist().waitlistId();

        // 취소 4건, 3 → 1 감소 4건을 섞어서 동시에 보낸다
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            if (i % 2 == 0) {
                tasks.add(() -> {
                    waitlistService.cancel(buyer, waitlistId);
                    return "cancel";
                });
            } else {
                tasks.add(() -> {
                    waitlistService.decreaseQuantity(buyer, waitlistId, 1);
                    return "decrease";
                });
            }
        }
        List<Outcome<String>> outcomes = runConcurrently(tasks);

        // 취소가 먼저면 감소는 전부 실패, 감소가 먼저 1건 성공해도 그 뒤 취소 1건은 성공한다
        assertThat(outcomes.stream().filter(outcome -> "cancel".equals(outcome.value())).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(outcome -> "decrease".equals(outcome.value())).count()).isLessThanOrEqualTo(1);
        assertThat(outcomes.stream().filter(outcome -> outcome.error() != null))
                .allSatisfy(outcome -> assertThat(errorCodeOf(outcome.error())).isIn(
                        WaitlistErrorCode.WAITLIST_NOT_ACTIVE,
                        WaitlistErrorCode.INVALID_DECREASE_QUANTITY));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM waitlists WHERE waitlist_id = ?", String.class, waitlistId)).isEqualTo("CANCELLED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT remaining_quantity FROM waitlists WHERE waitlist_id = ?", Integer.class, waitlistId)).isZero();
        assertThat(waitingQuantity(buyer)).isEqualTo(2);
    }

    // ---- 실행 도구 ----

    private record Outcome<T>(T value, Throwable error) {
    }

    /**
     * 모든 작업을 시작선에 세운 뒤 한꺼번에 출발시키고, 전부 끝날 때까지 기다린다.
     */
    private <T> List<Outcome<T>> runConcurrently(List<Callable<T>> tasks) throws InterruptedException {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Outcome<T>> outcomes = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    outcomes.add(new Outcome<>(future.get(30, TimeUnit.SECONDS), null));
                } catch (ExecutionException e) {
                    outcomes.add(new Outcome<>(null, e.getCause()));
                } catch (java.util.concurrent.TimeoutException e) {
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

    // ---- 데이터 도구 ----

    private Long createUser(String prefix) {
        User user = User.create(prefix + "@reket.com", "{bcrypt}hashed", "동시성", "010-0000-0000");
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

    private Long nextSequence() {
        return jdbcTemplate.queryForObject(
                "SELECT next_waitlist_sequence FROM inventories WHERE product_id = ?", Long.class, productId);
    }

    private Integer waitingQuantity(Long userId) {
        return jdbcTemplate.queryForObject(
                "SELECT waiting_quantity FROM user_product_quotas WHERE product_id = ? AND user_id = ?",
                Integer.class, productId, userId);
    }

    private Integer countWaitlists() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM waitlists WHERE product_id = ?", Integer.class, productId);
    }
}
