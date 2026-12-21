package com.goingon.reketbackend.domain.inventory.support;

import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

public abstract class ConcurrentRequests extends InventoryQuotaFixture {

    private static final int REQUESTS = 100;
    private static final int WORKERS = 8;

    protected record Results<T>(List<T> successes, List<ErrorCode> failures) {}

    protected <T> Results<T> race(Supplier<T> request) throws Exception {
        var pool = Executors.newFixedThreadPool(WORKERS);
        var ready = new CountDownLatch(WORKERS);
        var start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < REQUESTS; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("동시 요청 시작 시간 초과");
                    }
                    return tx.execute(status -> request.get());
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(90, TimeUnit.SECONDS)).as("전체 요청 완료").isTrue();

            List<T> successes = new ArrayList<>();
            List<ErrorCode> failures = new ArrayList<>();
            List<Throwable> unexpected = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    successes.add(future.get());
                } catch (ExecutionException ex) {
                    if (ex.getCause() instanceof BusinessException business) {
                        failures.add(business.getErrorCode());
                    } else {
                        unexpected.add(ex.getCause());
                    }
                }
            }
            if (!unexpected.isEmpty()) {
                AssertionError error = new AssertionError("시스템 예외 " + unexpected.size() + "건");
                unexpected.forEach(error::addSuppressed);
                throw error;
            }
            assertThat(successes.size() + failures.size()).isEqualTo(REQUESTS);
            return new Results<>(successes, failures);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).as("작업 스레드 종료").isTrue();
        }
    }
}
