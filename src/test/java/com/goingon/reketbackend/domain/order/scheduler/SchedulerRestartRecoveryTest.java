package com.goingon.reketbackend.domain.order.scheduler;

import com.goingon.reketbackend.ReketBackendApplication;
import com.goingon.reketbackend.domain.order.support.StockFlowFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 서버 재시작 후 만료 작업 복구 (#124, WBS 8.9).
 *
 * <p>이 테스트의 서버는 스케줄러가 꺼져 있다(테스트 공통 설정). 이것을 "내려가 있는 서버"로 보고, 그 사이 기한이 지난
 * 주문·배정과 배정 이벤트를 놓친 보류 재고를 만든다. 그다음 같은 DB·Redis에 스케줄러를 켠 애플리케이션을 새로 띄운다.
 * 새 서버는 이전 서버의 메모리 상태(예약된 작업, 이벤트) 없이 DB만 보고 모두 처리해야 한다.
 */
class SchedulerRestartRecoveryTest extends StockFlowFixture {

    @Autowired
    private MySQLContainer mysql;
    @Autowired
    private GenericContainer<?> redisContainer;

    @Test
    @DisplayName("8.9 서버가 내려간 사이 기한이 지난 주문·배정과 놓친 배정을, 새로 뜬 서버의 스케줄러가 DB만 보고 처리한다")
    void restartedServerRecoversPendingWork() throws Exception {
        // 1. 서버가 내려가 있는 동안 남은 상태
        stock(productId, 5, 0, 0, 0);
        long buyer = user();
        long expiredOrder = order(buyer, item(productId, 2)).order().orderId();
        setOrderDeadline(expiredOrder, now().minusMinutes(5));
        long liveOrder = order(buyer, item(productId, 1)).order().orderId(); // 아직 기한 전: 건드리면 안 된다

        long allocationProduct = createProduct();
        stock(allocationProduct, 0, 0, 0, 2);
        long waiter = user();
        long expiredAllocation = allocated(waiter, allocationProduct, 2);
        // 배정 시각보다 기한이 뒤여야 한다(ck_allocations_period): 배정 시각도 함께 과거로 옮긴다
        jdbc.update("UPDATE stock_allocations SET allocated_at = ?, expires_at = ? WHERE allocation_id = ?",
            now().minusHours(3).minusMinutes(5), now().minusMinutes(5), expiredAllocation);

        long missedProduct = createProduct();
        stock(missedProduct, 0, 0, 0, 2);
        long missedWaiter = user();
        waiting(missedWaiter, missedProduct, 2, 1); // 재고는 돌아왔는데 배정 이벤트가 유실된 상태

        // 2. 스케줄러를 켠 새 서버를 띄운다
        try (ConfigurableApplicationContext restarted = startServerWithSchedulers()) {
            awaitTrue("기한 지난 주문 만료", () -> "EXPIRED".equals(orderStatus(expiredOrder)));
            awaitTrue("기한 지난 배정 만료", () -> "EXPIRED".equals(allocationStatus(expiredAllocation)));
            awaitTrue("놓친 배정 보완", () -> hasReservedAllocation(missedWaiter, missedProduct));
            assertThat(restarted.isActive()).isTrue();
        }

        // 3. 결과: 필요한 것만 한 번씩 처리되고 수량이 맞는다
        assertThat(orderStatus(liveOrder)).isEqualTo("RESERVED");
        assertThat(movements(productId, "ORDER_EXPIRED")).isOne();
        assertStock(5, 4, 1, 0, 0);
        assertThat(movements(allocationProduct, "ALLOCATION_EXPIRED")).isOne();
        assertConsistent(productId);
        assertConsistent(allocationProduct);
        assertConsistent(missedProduct);
    }

    /**
     * 같은 DB·Redis를 쓰는 애플리케이션을 하나 더 띄운다. 웹 서버는 띄우지 않고, 스케줄러 주기만 1초로 줄인다.
     * 판매 마감 처리는 이 테스트와 관계없어 길게 둔다.
     * 값은 실행 인자로 넘긴다. builder의 properties()는 기본값이라 테스트 공통 설정(스케줄러 끔)에 덮인다.
     */
    private ConfigurableApplicationContext startServerWithSchedulers() {
        return new SpringApplicationBuilder(ReketBackendApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--spring.datasource.url=" + mysql.getJdbcUrl(),
                "--spring.datasource.username=" + mysql.getUsername(),
                "--spring.datasource.password=" + mysql.getPassword(),
                "--spring.data.redis.host=" + redisContainer.getHost(),
                "--spring.data.redis.port=" + redisContainer.getMappedPort(6379),
                "--server.port=0",
                "--management.server.port=0",
                "--reket.scheduling.enabled=true",
                "--reket.order.expire-delay=PT1S",
                "--reket.allocation.expire-delay=PT1S",
                "--reket.allocation.retry-delay=PT1S",
                "--reket.allocation.close-delay=PT1H");
    }

    private boolean hasReservedAllocation(long user, long product) {
        return jdbc.queryForObject("""
            SELECT COUNT(*) FROM stock_allocations a JOIN waitlists w USING (waitlist_id)
            WHERE w.product_id = ? AND w.user_id = ? AND a.status = 'RESERVED'""", Integer.class, product, user) == 1;
    }

    private static void awaitTrue(String what, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + ": 새 서버가 20초 안에 처리하지 않았습니다.");
            }
            Thread.sleep(200);
        }
    }
}
