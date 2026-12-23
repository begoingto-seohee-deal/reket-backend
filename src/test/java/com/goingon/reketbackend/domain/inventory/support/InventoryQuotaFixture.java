package com.goingon.reketbackend.domain.inventory.support;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.inventory.service.InventoryService;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mysql.MySQLContainer;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=10")
@Import(TestcontainersConfiguration.class)
public abstract class InventoryQuotaFixture {

    protected JdbcTemplate jdbc;
    protected TransactionTemplate tx;
    protected InventoryService inventory;
    protected QuotaService quota;
    protected long userId;
    protected long productId;
    private long categoryId;
    private long storeId;
    protected long eventId;

    @BeforeEach
    void prepare(@Autowired JdbcTemplate jdbc, @Autowired TransactionTemplate tx,
                 @Autowired InventoryService inventory, @Autowired QuotaService quota,
                 @Autowired MySQLContainer mysql) throws Exception {
        this.jdbc = jdbc;
        this.tx = tx;
        this.inventory = inventory;
        this.quota = quota;
        try (var connection = jdbc.getDataSource().getConnection()) {
            assertThat(connection.getMetaData().getURL().split("\\?")[0])
                .isEqualTo(mysql.getJdbcUrl().split("\\?")[0]);
        }

        tx.executeWithoutResult(status -> {
            String token = UUID.randomUUID().toString();
            userId = insert("""
                INSERT INTO users(email, password, name, phone_number)
                VALUES (?, 'unused', '테스트 사용자', '01000000000')
                """, token + "@example.test");
            categoryId = insert("INSERT INTO categories(name) VALUES (?)", token);
            storeId = insert("""
                INSERT INTO stores(user_id, category_id, name, phone_number, business_registration_number)
                VALUES (?, ?, '테스트 상점', '01000000000', '0000000000')
                """, userId, categoryId);
            eventId = insert("""
                INSERT INTO sale_events(store_id, title, start_at, end_at, cancel_deadline_at, allocation_end_at)
                VALUES (?, '테스트 판매', '2026-01-01', '2026-01-03', '2026-01-02', '2026-01-04')
                """, storeId);
            productId = createProduct();
        });
    }

    // INSERT와 LAST_INSERT_ID는 같은 트랜잭션의 동일한 커넥션에서 실행한다.
    private long insert(String sql, Object... args) {
        jdbc.update(sql, args);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    protected long createProduct() {
        return insert("""
            INSERT INTO products(event_id, name, price, purchase_limit) VALUES (?, '상품', 1000, 5)
            """, eventId);
    }

    protected void stock(long id, int available, int hold, int confirmed, int pending) {
        jdbc.update("""
            INSERT INTO inventories(product_id, total_stock, available_stock, hold_stock, confirmed_stock, pending_stock)
            VALUES (?, ?, ?, ?, ?, ?)
            """, id, available + hold + confirmed + pending, available, hold, confirmed, pending);
    }

    protected long allocation(int quantity) {
        long waitlistId = insert("""
            INSERT INTO waitlists(user_id, product_id, queue_sequence, requested_quantity,
                                  remaining_quantity, idempotency_key)
            VALUES (?, ?, 1, ?, 0, ?)
            """, userId, productId, quantity, UUID.randomUUID().toString());
        return insert("""
            INSERT INTO stock_allocations(waitlist_id, quantity, allocated_at, expires_at)
            VALUES (?, ?, '2026-01-02 10:00:00', '2026-01-02 13:00:00')
            """, waitlistId, quantity);
    }

    protected void seedQuota(int confirmed, int held, int waiting) {
        jdbc.update("""
            INSERT INTO user_product_quotas(product_id, user_id, confirmed_quantity, held_quantity, waiting_quantity)
            VALUES (?, ?, ?, ?, ?)
            """, productId, userId, confirmed, held, waiting);
    }

    protected void withQuotaLock(Runnable action) {
        tx.executeWithoutResult(status -> {
            inventory.lockByProductId(productId);
            quota.lockOrCreate(productId, userId);
            action.run();
        });
    }

    // 잠금 보유 중에는 공유 잠금도 실패하고, 커밋 직후에는 같은 연결에서 성공해야 한다.
    protected void assertExclusiveLock(Runnable acquire, String sql, long... ids) throws SQLException {
        try (var other = jdbc.getDataSource().getConnection();
             var probe = other.prepareStatement(sql)) {
            other.setAutoCommit(false);
            for (int i = 0; i < ids.length; i++) {
                probe.setLong(i + 1, ids[i]);
            }

            tx.executeWithoutResult(status -> {
                acquire.run();
                SQLException blocked = assertThrows(SQLException.class, probe::executeQuery);
                assertThat(blocked.getErrorCode()).isEqualTo(3572); // ER_LOCK_NOWAIT
            });

            try (var rows = probe.executeQuery()) {
                assertThat(rows.next()).isTrue();
            }
            other.rollback();
        }
    }

    protected String releaseKey() {
        return "PENDING_RELEASE:" + productId + ":" + UUID.randomUUID();
    }

    protected void assertStock(int total, int available, int hold, int confirmed, int pending) {
        jdbc.queryForObject("""
            SELECT total_stock, available_stock, hold_stock, confirmed_stock, pending_stock
            FROM inventories WHERE product_id = ?
            """, (rs, row) -> {
            int actualTotal = rs.getInt(1);
            int a = rs.getInt(2);
            int h = rs.getInt(3);
            int c = rs.getInt(4);
            int p = rs.getInt(5);
            assertThat(List.of(actualTotal, a, h, c, p))
                .containsExactly(total, available, hold, confirmed, pending).allMatch(value -> value >= 0);
            assertThat(actualTotal).isEqualTo(a + h + c + p);
            return actualTotal;
        }, productId);
    }

    protected void assertQuota(int confirmed, int held, int waiting) {
        // queryForObject는 행이 없거나 두 건 이상인 경우에도 실패한다.
        jdbc.queryForObject("""
            SELECT confirmed_quantity, held_quantity, waiting_quantity, purchase_limit
            FROM user_product_quotas JOIN products USING (product_id)
            WHERE product_id = ? AND user_id = ?
            """, (rs, row) -> {
            int c = rs.getInt(1);
            int h = rs.getInt(2);
            int w = rs.getInt(3);
            assertThat(List.of(c, h, w)).containsExactly(confirmed, held, waiting).allMatch(value -> value >= 0);
            assertThat(c + h + w).isLessThanOrEqualTo(rs.getInt(4));
            return w;
        }, productId, userId);
    }

    protected int quotaCount() {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM user_product_quotas WHERE product_id = ? AND user_id = ?
            """, Integer.class, productId, userId);
    }

    protected long nextSequence() {
        return jdbc.queryForObject("SELECT next_waitlist_sequence FROM inventories WHERE product_id = ?",
            Long.class, productId);
    }

    protected int historyCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM inventory_histories WHERE product_id = ?",
            Integer.class, productId);
    }

    protected void assertHistory(String key, Long allocationId, int quantity, String from, String to, String event) {
        jdbc.queryForObject("""
            SELECT product_id, allocation_id, quantity, from_state, to_state, event_type, movement_key
            FROM inventory_histories WHERE movement_key = ?
            """, (rs, row) -> {
            assertThat(rs.getLong("product_id")).isEqualTo(productId);
            assertThat(rs.getObject("allocation_id", Long.class)).isEqualTo(allocationId);
            assertThat(rs.getInt("quantity")).isEqualTo(quantity);
            assertThat(rs.getString("from_state")).isEqualTo(from);
            assertThat(rs.getString("to_state")).isEqualTo(to);
            assertThat(rs.getString("event_type")).isEqualTo(event);
            assertThat(rs.getString("movement_key")).isEqualTo(key);
            return key;
        }, key);
    }

    @AfterEach
    void cleanUp() {
        if (productId == 0) {
            return;
        }
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                DELETE h FROM inventory_histories h JOIN products p USING (product_id) WHERE p.event_id = ?
                """, eventId);
            jdbc.update("""
                DELETE n FROM notifications n JOIN stock_allocations a USING (allocation_id)
                JOIN waitlists w USING (waitlist_id) WHERE w.product_id = ?
                """, productId);
            jdbc.update("""
                DELETE a FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
                WHERE w.product_id = ?
                """, productId);
            jdbc.update("DELETE FROM waitlists WHERE product_id = ?", productId);
            jdbc.update("DELETE FROM user_product_quotas WHERE product_id = ?", productId);
            jdbc.update("""
                DELETE i FROM inventories i JOIN products p USING (product_id) WHERE p.event_id = ?
                """, eventId);
            jdbc.update("DELETE FROM products WHERE event_id = ?", eventId);
            jdbc.update("DELETE FROM sale_events WHERE event_id = ?", eventId);
            jdbc.update("DELETE FROM stores WHERE store_id = ?", storeId);
            jdbc.update("DELETE FROM categories WHERE category_id = ?", categoryId);
            jdbc.update("DELETE FROM users WHERE user_id = ?", userId);
        });
    }
}
