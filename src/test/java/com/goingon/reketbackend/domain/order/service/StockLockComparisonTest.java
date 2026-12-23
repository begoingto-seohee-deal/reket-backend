package com.goingon.reketbackend.domain.order.service;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.mysql.MySQLContainer;

import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongPredicate;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 재고 차감 방식 비교: 비관적 락과 조건부 UPDATE (WBS 8.10, #112).
 * <p>
 * 한도·주문·주문 상품·이력 저장은 모두 같고 재고를 차감하는 방법과 순서만 다르다.
 * 초과 판매가 없는지는 항상 확인하고, 속도 측정은 환경 변수를 켰을 때만 실행한다(약 3분).
 * <pre>LOCK_BENCHMARK=true ./gradlew test --rerun --tests '*StockLockComparisonTest' -i</pre>
 */
@TestPropertySource(properties = "spring.datasource.hikari.connection-timeout=30000")
class StockLockComparisonTest extends InventoryQuotaFixture {

    private static final int BUYERS = 100;
    private static final int CONNECTIONS = 10; // InventoryQuotaFixture의 maximum-pool-size
    private static final int ROUNDS = 9;
    private static final int BURST_ROUNDS = 5;
    private static final int PLENTY = 1_000_000;

    enum Strategy {
        /** 지금 주문 코드와 같은 순서: 재고 행을 잠그고 읽은 뒤, 주문을 저장하고 차감한다 */
        PESSIMISTIC_LOCK,
        /** 읽지 않고 먼저 차감한다. 0행이면 품절 */
        CONDITIONAL_FIRST,
        /** 주문을 먼저 저장하고 마지막에 차감한다. 0행이면 전체 롤백. 재고 행을 가장 짧게 잡는다 */
        CONDITIONAL_LAST
    }

    /** lockWaits, lockWaitMillis: 이 측정 동안 InnoDB가 행 잠금을 기다린 횟수와 시간의 합 */
    private record Result(int sold, int soldOut, double seconds, long[] nanos, long lockWaits, long lockWaitMillis) {

        double perSecond() {
            return (sold + soldOut) / seconds;
        }

        double millisAt(double percentile) {
            return StockLockComparisonTest.millisAt(nanos, percentile);
        }
    }

    private static double millisAt(long[] sortedNanos, double percentile) {
        return sortedNanos[(int) Math.ceil(sortedNanos.length * percentile) - 1] / 1_000_000.0;
    }

    private final AtomicLong sequence = new AtomicLong();
    private String emailSuffix;
    private List<Long> buyers;

    @BeforeEach
    void createBuyers() {
        emailSuffix = "-" + UUID.randomUUID() + "@example.test";
        buyers = createBuyers(BUYERS);
    }

    private List<Long> createBuyers(int size) {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            rows.add(new Object[]{UUID.randomUUID() + emailSuffix});
        }
        jdbc.batchUpdate("""
            INSERT INTO users(email, password, name, phone_number)
            VALUES (?, 'unused', '구매자', '01000000000')""", rows);
        List<Long> ids = jdbc.queryForList("SELECT user_id FROM users WHERE email LIKE ? ORDER BY user_id DESC LIMIT ?",
            Long.class, "%" + emailSuffix, size);
        assertThat(ids).hasSize(size);
        return ids;
    }

    // 상위 클래스 정리보다 먼저 실행된다: 구매자를 참조하는 행부터 지운다.
    @AfterEach
    void removeOrdersAndBuyers() {
        removeOrders();
        jdbc.update("DELETE FROM users WHERE email LIKE ?", "%" + emailSuffix);
    }

    @ParameterizedTest
    @EnumSource(Strategy.class)
    @DisplayName("재고 10개에 서로 다른 사용자 100명이 동시에 주문하면 어떤 방식이든 10개만 팔린다")
    void neverOversells(Strategy strategy) throws Exception {
        stock(productId, 10, 0, 0, 0);

        Result result = run(strategy, BUYERS, 0);

        assertThat(result.sold()).isEqualTo(10);
        assertThat(result.soldOut()).isEqualTo(BUYERS - 10);
        assertConsistent(10, result.sold());
    }

    /**
     * 주문 시간은 대부분 DB 왕복과 커밋할 때의 디스크 쓰기다. 둘을 나눠 보려고 디스크 대기가 있을 때(MySQL 기본값)와
     * 없을 때를 따로 잰다. 왕복 시간은 환경마다 크게 다르므로 SELECT 1의 시간을 함께 출력한다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "LOCK_BENCHMARK", matches = "true")
    @DisplayName("측정: 디스크 대기, 동시 요청 수, 재고 유무에 따른 처리량·응답 시간")
    void measure(@Autowired MySQLContainer mysql) throws Exception {
        stock(productId, PLENTY, 0, 0, 0);
        Map<String, Map<Strategy, List<Result>>> results = new TreeMap<>();
        try {
            for (boolean diskWait : new boolean[]{true, false}) {
                setDiskWait(mysql, diskWait);
                String disk = diskWait ? "디스크 대기 있음" : "디스크 대기 없음";
                for (Strategy strategy : Strategy.values()) {
                    measureOnce(strategy, CONNECTIONS, PLENTY, 1_000); // 예열. 결과는 버린다
                }
                for (int round = 0; round < ROUNDS; round++) {
                    for (int threads : new int[]{1, CONNECTIONS}) {
                        measureInTurn(results, "%s, 재고 있음, 동시 %d".formatted(disk, threads),
                            round, threads, PLENTY);
                    }
                    measureInTurn(results, "%s, 품절 이후, 동시 %d".formatted(disk, CONNECTIONS),
                        round, CONNECTIONS, 0);
                }
                System.out.printf("BENCH %s, DB 왕복(SELECT 1) 중앙값 %.2fms%n", disk, roundTripMillis());
            }
        } finally {
            setDiskWait(mysql, true);
        }
        results.forEach(this::print);
    }

    /** 세 방식을 바로 이어서 잰다. 회차마다 시작 방식을 바꿔 순서 때문에 한 방식만 유리해지지 않게 한다. */
    private void measureInTurn(Map<String, Map<Strategy, List<Result>>> results, String condition,
                               int round, int threads, int stock) throws Exception {
        for (int turn = 0; turn < Strategy.values().length; turn++) {
            Strategy strategy = Strategy.values()[(round + turn) % Strategy.values().length];
            results.computeIfAbsent(condition, key -> new EnumMap<>(Strategy.class))
                .computeIfAbsent(strategy, key -> new ArrayList<>())
                .add(measureOnce(strategy, threads, stock, stock == 0 ? 200 : 500));
        }
    }

    /**
     * 처리량은 회차별 값의 중앙값, 응답 시간은 모든 회차의 요청을 합친 값이다.
     * 배율은 같은 회차의 비관적 락과 비교한 처리량이다. CSV 줄은 회차별 원본이다.
     */
    private void print(String condition, Map<Strategy, List<Result>> byStrategy) {
        List<Result> base = byStrategy.get(Strategy.PESSIMISTIC_LOCK);
        byStrategy.forEach((strategy, runs) -> {
            double[] ratios = IntStream.range(0, ROUNDS)
                .mapToDouble(i -> runs.get(i).perSecond() / base.get(i).perSecond()).sorted().toArray();
            double[] perSecond = runs.stream().mapToDouble(Result::perSecond).sorted().toArray();
            long[] nanos = runs.stream().flatMapToLong(run -> Arrays.stream(run.nanos())).sorted().toArray();
            long waits = runs.stream().mapToLong(Result::lockWaits).sum();
            long waitMillis = runs.stream().mapToLong(Result::lockWaitMillis).sum();
            System.out.printf("BENCH %s | %-17s | 초당 %.0f건 (%.0f~%.0f) | 요청 %d건 중앙값 %.1f P95 %.1f P99 %.1fms"
                    + " | 잠금 대기 %d회 평균 %.1fms | 배율 %.2f (%.2f~%.2f)%n",
                condition, strategy, median(perSecond), perSecond[0], perSecond[ROUNDS - 1], nanos.length,
                millisAt(nanos, 0.5), millisAt(nanos, 0.95), millisAt(nanos, 0.99),
                waits, waits == 0 ? 0.0 : (double) waitMillis / waits, median(ratios), ratios[0], ratios[ROUNDS - 1]);
            for (int i = 0; i < ROUNDS; i++) {
                Result run = runs.get(i);
                System.out.printf("CSV,\"%s\",%s,%d,%d,%d,%.3f,%.1f,%.2f,%.2f,%.2f,%d,%d%n", condition, strategy, i + 1,
                    run.sold(), run.soldOut(), run.seconds(), run.perSecond(), run.millisAt(0.5), run.millisAt(0.95),
                    run.millisAt(0.99), run.lockWaits(), run.lockWaitMillis());
            }
        });
    }

    /**
     * 재고 100개에 서로 다른 1,000명이 한꺼번에 한 번씩 주문하는 상황. 요청 처리 스레드는 톰캣 기본값과 같은 200개,
     * DB 연결은 10개이고 연결을 3초 안에 못 받으면 운영과 같이 실패한다. 실제 주문 서비스도 함께 잰다.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "LOCK_BENCHMARK", matches = "true")
    @DisplayName("측정: 재고 100개에 1,000명이 한꺼번에 주문할 때 걸리는 시간")
    void measureBurst(@Autowired OrderService orderService, @Autowired Clock clock,
                      @Autowired HikariDataSource dataSource) throws Exception {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("UPDATE sale_events SET start_at = ?, end_at = ?, cancel_deadline_at = ?, allocation_end_at = ? "
            + "WHERE event_id = ?", now.minusHours(1), now.plusDays(1), now.plusDays(2), now.plusDays(3), eventId);
        stock(productId, 100, 0, 0, 0);
        List<Long> crowd = createBuyers(1_000);

        Map<String, LongPredicate> orders = new LinkedHashMap<>();
        for (Strategy strategy : Strategy.values()) {
            orders.put(strategy.name(), buyerId -> order(strategy, buyerId));
        }
        orders.put("ORDER_SERVICE", buyerId -> orderService.create(buyerId, eventId, new CreateOrderRequest(
            List.of(new OrderItemRequest(productId, 1))), "burst-" + buyerId).created());
        List<String> names = List.copyOf(orders.keySet());

        try {
            dataSource.getHikariConfigMXBean().setConnectionTimeout(3_000);
            for (int round = 0; round < BURST_ROUNDS; round++) {
                for (int turn = 0; turn < names.size(); turn++) {
                    String name = names.get((round + turn) % names.size());
                    removeOrders();
                    jdbc.update("UPDATE inventories SET total_stock = 100, available_stock = 100, hold_stock = 0 "
                        + "WHERE product_id = ?", productId);
                    burst(name, round + 1, crowd, orders.get(name));
                }
            }
        } finally {
            dataSource.getHikariConfigMXBean().setConnectionTimeout(30_000);
        }
    }

    private void burst(String name, int round, List<Long> crowd, LongPredicate order) throws Exception {
        AtomicLong lastSale = new AtomicLong();
        AtomicInteger sold = new AtomicInteger();
        Map<String, AtomicInteger> errors = new ConcurrentHashMap<>();
        CountDownLatch start = new CountDownLatch(1);
        long[] lockBefore = rowLockStatus();
        long[] began = new long[1];
        List<Long> elapsed = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(200)) {
            List<Future<Long>> futures = new ArrayList<>();
            for (long buyerId : crowd) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        if (order.test(buyerId)) {
                            sold.incrementAndGet();
                            lastSale.accumulateAndGet(System.nanoTime(), Math::max);
                        }
                    } catch (RuntimeException e) {
                        errors.computeIfAbsent(e.getClass().getSimpleName(), key -> new AtomicInteger())
                            .incrementAndGet();
                    }
                    return System.nanoTime() - began[0]; // 모두가 동시에 눌렀으므로 시작부터 응답까지가 기다린 시간이다
                }));
            }
            began[0] = System.nanoTime();
            start.countDown();
            for (Future<Long> future : futures) {
                elapsed.add(future.get(60, TimeUnit.SECONDS));
            }
        }
        long[] nanos = elapsed.stream().mapToLong(Long::longValue).sorted().toArray();
        long[] lockAfter = rowLockStatus();
        int failed = errors.values().stream().mapToInt(AtomicInteger::get).sum();
        System.out.printf("BURST,%s,%d,%d,%d,%d,\"%s\",%.3f,%.3f,%.0f,%.0f,%.0f,%d,%d%n", name, round, sold.get(),
            crowd.size() - sold.get() - failed, failed, errors, (lastSale.get() - began[0]) / 1e9,
            nanos[nanos.length - 1] / 1e9, millisAt(nanos, 0.5), millisAt(nanos, 0.95), millisAt(nanos, 0.99),
            lockAfter[0] - lockBefore[0], lockAfter[1] - lockBefore[1]);

        assertConsistent(100, sold.get());
        assertThat(sold.get()).isLessThanOrEqualTo(100);
    }

    /** InnoDB 행 잠금 대기 누적값: 횟수, 시간(ms) */
    private long[] rowLockStatus() {
        long[] status = new long[2];
        jdbc.query("SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_row_lock_waits', 'Innodb_row_lock_time')",
            row -> {
                status[row.getString(1).equals("Innodb_row_lock_waits") ? 0 : 1] = row.getLong(2);
            });
        return status;
    }

    private double median(double[] sorted) {
        return sorted[sorted.length / 2];
    }

    private double roundTripMillis() {
        return median(IntStream.range(0, 200).mapToDouble(i -> {
            long began = System.nanoTime();
            jdbc.queryForObject("SELECT 1", Integer.class);
            return (System.nanoTime() - began) / 1_000_000.0;
        }).sorted().toArray());
    }

    /** InnoDB 로그와 바이너리 로그 둘 다 커밋할 때 디스크를 기다린다. 하나만 끄면 대기가 남는다. */
    private void setDiskWait(MySQLContainer mysql, boolean wait) throws Exception {
        var result = mysql.execInContainer("mysql", "-uroot", "-p" + mysql.getPassword(), "-e",
            "SET GLOBAL innodb_flush_log_at_trx_commit = %d; SET GLOBAL sync_binlog = %d"
                .formatted(wait ? 1 : 2, wait ? 1 : 0));
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }

    private Result measureOnce(Strategy strategy, int threads, int stock, long millis) throws Exception {
        // 매번 빈 주문에서 시작해 데이터 양이 결과에 섞이지 않게 한다
        removeOrders();
        jdbc.update("UPDATE inventories SET total_stock = ?, available_stock = ?, hold_stock = 0 WHERE product_id = ?",
            stock, stock, productId);

        Result result = run(strategy, threads, millis);
        assertConsistent(stock, result.sold());
        return result;
    }

    /** 스레드마다 다른 사용자로 주문한다. millis가 0이면 한 번씩만, 아니면 그 시간 동안 쉬지 않고 반복한다. */
    private Result run(Strategy strategy, int threads, long millis) throws Exception {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        long[] lockBefore = rowLockStatus();
        AtomicLong sold = new AtomicLong();
        AtomicLong soldOut = new AtomicLong();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<List<Long>>> futures = new ArrayList<>();
            for (long buyerId : buyers.subList(0, threads)) {
                futures.add(pool.submit(() -> {
                    List<Long> nanos = new ArrayList<>();
                    ready.countDown();
                    start.await();
                    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
                    do {
                        long began = System.nanoTime();
                        (order(strategy, buyerId) ? sold : soldOut).incrementAndGet();
                        nanos.add(System.nanoTime() - began);
                    } while (System.nanoTime() < deadline);
                    return nanos;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            long began = System.nanoTime();
            start.countDown();

            List<Long> all = new ArrayList<>();
            for (Future<List<Long>> future : futures) {
                all.addAll(future.get(60, TimeUnit.SECONDS)); // 오류가 한 건이라도 나면 테스트가 실패한다
            }
            double seconds = (System.nanoTime() - began) / 1_000_000_000.0;
            long[] nanos = all.stream().mapToLong(Long::longValue).toArray();
            Arrays.sort(nanos);
            long[] lockAfter = rowLockStatus();
            return new Result(sold.intValue(), soldOut.intValue(), seconds, nanos,
                lockAfter[0] - lockBefore[0], lockAfter[1] - lockBefore[1]);
        }
    }

    private boolean order(Strategy strategy, long buyerId) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            switch (strategy) {
                case PESSIMISTIC_LOCK -> {
                    int available = jdbc.queryForObject(
                        "SELECT available_stock FROM inventories WHERE product_id = ? FOR UPDATE",
                        Integer.class, productId);
                    if (available < 1) {
                        return false;
                    }
                    saveOrder(buyerId);
                    assertThat(decrease()).isTrue();
                }
                case CONDITIONAL_FIRST -> {
                    if (!decrease()) {
                        return false;
                    }
                    saveOrder(buyerId);
                }
                case CONDITIONAL_LAST -> {
                    saveOrder(buyerId);
                    if (!decrease()) {
                        status.setRollbackOnly();
                        return false;
                    }
                }
            }
            return true;
        }));
    }

    /** InventoryMapper.moveAvailableToHold와 같은 조건 */
    private boolean decrease() {
        return jdbc.update("""
            UPDATE inventories SET available_stock = available_stock - 1, hold_stock = hold_stock + 1
            WHERE product_id = ? AND available_stock >= 1""", productId) == 1;
    }

    /** 세 방식이 똑같이 하는 일: 한도, 주문, 주문 상품, 재고 이력 저장 */
    private void saveOrder(long buyerId) {
        String key = "LOCK_COMPARISON:" + productId + ":" + sequence.incrementAndGet();
        jdbc.update("""
            INSERT INTO user_product_quotas(user_id, product_id, held_quantity) VALUES (?, ?, 1)
            ON DUPLICATE KEY UPDATE held_quantity = held_quantity + 1""", buyerId, productId);

        GeneratedKeyHolder orderId = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                INSERT INTO orders(user_id, event_id, order_type, total_price, reserved_at, expires_at, idempotency_key)
                VALUES (?, ?, 'FIRST_COME', 1000, '2026-01-02 10:00:00', '2026-01-02 10:10:00', ?)
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, buyerId);
            statement.setLong(2, eventId);
            statement.setString(3, key);
            return statement;
        }, orderId);
        jdbc.update("""
            INSERT INTO order_items(order_id, product_id, product_name, quantity, unit_price)
            VALUES (?, ?, '상품', 1, 1000)""", orderId.getKey(), productId);
        jdbc.update("""
            INSERT INTO inventory_histories(order_id, product_id, from_state, to_state, quantity, event_type, movement_key)
            VALUES (?, ?, 'AVAILABLE', 'HOLD', 1, 'ORDER_RESERVED', ?)""", orderId.getKey(), productId, key);
    }

    /** 성공 응답 수, 주문, 재고, 한도, 이력이 모두 같은 수량이어야 한다 */
    private void assertConsistent(int stock, int sold) {
        assertStock(stock, stock - sold, sold, 0, 0);
        assertThat(count("SELECT COALESCE(SUM(quantity), 0) FROM order_items WHERE product_id = ?"))
            .isEqualTo(sold);
        assertThat(count("SELECT COALESCE(SUM(held_quantity), 0) FROM user_product_quotas WHERE product_id = ?"))
            .isEqualTo(sold);
        assertThat(historyCount()).isEqualTo(sold);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, productId);
    }

    private void removeOrders() {
        jdbc.update("DELETE FROM inventory_histories WHERE product_id = ?", productId);
        jdbc.update("DELETE FROM order_items WHERE product_id = ?", productId);
        jdbc.update("DELETE FROM orders WHERE event_id = ?", eventId);
        jdbc.update("DELETE FROM user_product_quotas WHERE product_id = ?", productId);
    }
}
