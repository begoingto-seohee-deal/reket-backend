package com.goingon.reketbackend.domain.allocation.event;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.order.dto.request.CreateOrderRequest;
import com.goingon.reketbackend.domain.order.dto.request.OrderItemRequest;
import com.goingon.reketbackend.domain.order.service.OrderService;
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
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주문 취소가 몰려도 배정 때문에 DB 연결이 고갈되지 않는다 (#80).
 * <p>
 * 배정을 요청 스레드에서 하면 취소 요청마다 연결을 두 개 잡아, 연결 풀(10)보다 많은 동시 취소에서 3초 대기·실패가 났다.
 * 배정을 전용 실행기로 넘긴 뒤에는 취소가 바로 끝나고, 배정은 뒤에서 이어진다.
 * 실제로 커밋해야 해서 @Transactional 롤백을 쓰지 않고, 만든 데이터를 끝나면 지운다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "reket.allocation.listener-async=true")
class AsyncAllocationOnCancelTest {

    private static final int CONCURRENT = 20;   // 연결 풀 10의 두 배 (#80 재현에서 일부 실패한 수)

    @Autowired
    private OrderService orderService;

    @Autowired
    private WaitlistService waitlistService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private final String tag = UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> userIds = new ArrayList<>();
    private Long storeId;
    private Long eventId;
    private Long productId;

    @BeforeEach
    void setUp() {
        Long seller = createUser("seller");
        Long categoryId = jdbcTemplate.queryForObject("SELECT MIN(category_id) FROM categories", Long.class);
        jdbcTemplate.update("""
                INSERT INTO stores (user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '비동기 상점', '02-123-4567', '123-45-67890')""", seller, categoryId);
        storeId = lastInsertId();
        LocalDateTime now = LocalDateTime.now(clock);
        jdbcTemplate.update("""
                INSERT INTO sale_events (store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '비동기 이벤트', ?, ?, ?, ?)""",
                storeId, now.minusDays(1), now.plusDays(9), now.plusDays(9), now.plusDays(14));
        eventId = lastInsertId();
        jdbcTemplate.update("INSERT INTO products (event_id, name, price, purchase_limit) VALUES (?, '비동기 모찌', 3000, 5)",
                eventId);
        productId = lastInsertId();
        jdbcTemplate.update("""
                INSERT INTO inventories (product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
                VALUES (?, ?, ?, 0, 0, 0)""", productId, CONCURRENT, CONCURRENT);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM inventory_histories WHERE product_id = ?", productId);
        jdbcTemplate.update("""
                DELETE n FROM notifications n JOIN stock_allocations a ON a.allocation_id = n.allocation_id
                JOIN waitlists w ON w.waitlist_id = a.waitlist_id WHERE w.product_id = ?""", productId);
        jdbcTemplate.update("""
                DELETE a FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                WHERE w.product_id = ?""", productId);
        jdbcTemplate.update("DELETE FROM waitlists WHERE product_id = ?", productId);
        jdbcTemplate.update("DELETE i FROM order_items i JOIN orders o ON o.order_id = i.order_id WHERE o.event_id = ?", eventId);
        jdbcTemplate.update("DELETE FROM orders WHERE event_id = ?", eventId);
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
    @DisplayName("연결 풀의 두 배만큼 주문을 동시에 취소해도 모두 3초 안에 성공하고, 돌아온 재고는 뒤에서 대기자에게 모두 배정된다")
    void concurrentCancelsDoNotExhaustConnections() throws Exception {
        // 재고 20개를 20명이 1개씩 주문 → 품절 → 다른 20명이 1개씩 대기
        List<Long[]> orders = new ArrayList<>();
        for (int i = 0; i < CONCURRENT; i++) {
            Long buyer = createUser("buyer" + i);
            Long orderId = orderService.create(buyer, eventId,
                    new CreateOrderRequest(List.of(new OrderItemRequest(productId, 1))), "async-" + tag + "-" + i)
                    .order().orderId();
            orders.add(new Long[]{buyer, orderId});
        }
        for (int i = 0; i < CONCURRENT; i++) {
            waitlistService.apply(createUser("waiter" + i), new WaitlistApplyRequest(productId, 1), "async-w-" + tag + "-" + i);
        }

        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        long elapsedMillis;
        try (ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT)) {
            for (Long[] order : orders) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return orderService.cancel(order[0], order[1]);
                }));
            }
            long begin = System.nanoTime();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(20, TimeUnit.SECONDS);   // 하나라도 연결을 못 얻으면 여기서 예외로 실패한다
            }
            elapsedMillis = (System.nanoTime() - begin) / 1_000_000;
        }

        // 취소가 연결을 기다리며 connection-timeout(3초)에 걸리지 않았다
        assertThat(elapsedMillis).as("동시 취소 전체 시간(ms)").isLessThan(3_000);

        // 배정은 전용 실행기에서 뒤이어 끝난다: 대기자 20명이 1개씩, 보류 재고 0
        awaitAllocations(CONCURRENT);
        Map<String, Object> stock = jdbcTemplate.queryForMap(
                "SELECT available_stock, hold_stock, confirmed_stock, pending_stock FROM inventories WHERE product_id = ?",
                productId);
        assertThat(stock.get("available_stock")).isEqualTo(0);
        assertThat(stock.get("hold_stock")).isEqualTo(CONCURRENT);
        assertThat(stock.get("confirmed_stock")).isEqualTo(0);
        assertThat(stock.get("pending_stock")).isEqualTo(0);
    }

    // ---- 도구 ----

    private void awaitAllocations(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        int count = 0;
        while (System.nanoTime() < deadline) {
            count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM stock_allocations a JOIN waitlists w ON w.waitlist_id = a.waitlist_id
                    WHERE w.product_id = ? AND a.status = 'RESERVED'""", Integer.class, productId);
            Integer pending = jdbcTemplate.queryForObject(
                    "SELECT pending_stock FROM inventories WHERE product_id = ?", Integer.class, productId);
            if (count == expected && pending == 0) {
                return;
            }
            Thread.sleep(100);
        }
        assertThat(count).as("10초 안에 배정된 수").isEqualTo(expected);
    }

    private Long createUser(String prefix) {
        User user = User.create(prefix + "-" + tag + "@reket.com", "{bcrypt}hashed", "비동기", "010-0000-0000");
        userMapper.insert(user);
        userIds.add(user.getUserId());
        return user.getUserId();
    }

    private Long lastInsertId() {
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
