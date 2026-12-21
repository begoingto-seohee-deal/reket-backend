package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.exception.ProductErrorCode;
import com.goingon.reketbackend.domain.product.support.ProductFixture;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

class ProductConcurrencyTest extends ProductFixture {

    @Test
    @DisplayName("상품명과 가격을 동시에 수정해도 서로의 변경을 덮어쓰지 않는다")
    void independentFields() throws Exception {
        var price = new UpdateProductRequest(null, null, null, 2500L, null, null);

        race(() -> products.updateProduct(userId, productId, change("새 이름", null)),
            () -> products.updateProduct(userId, productId, price));

        tx.executeWithoutResult(status -> {
            var detail = products.getProductDetail(productId);
            assertThat(detail.name()).isEqualTo("새 이름");
            assertThat(detail.price()).isEqualTo(2500L);
            assertAdjustments();
        });
    }

    @Test
    @DisplayName("삭제가 먼저면 수정은 거절되고 수정이 먼저면 변경 내용과 이력이 삭제 후에도 남는다")
    void updateAndDelete() throws Exception {
        var updated = new java.util.concurrent.atomic.AtomicBoolean();

        race(() -> {
            try {
                products.updateProduct(userId, productId, change("변경", 12));
                updated.set(true);
            } catch (BusinessException e) {
                assertThat(e.getErrorCode()).isEqualTo(ProductErrorCode.PRODUCT_NOT_FOUND);
            }
        }, () -> products.deleteProduct(userId, productId));

        tx.executeWithoutResult(status -> {
            assertThat(deleted()).isTrue();
            assertThat(jdbc.queryForObject("SELECT name FROM products WHERE product_id = ?", String.class, productId))
                .isEqualTo(updated.get() ? "변경" : "상품");
            assertAdjustments(updated.get() ? new int[]{12} : new int[0]);
        });
    }

    @Test
    @DisplayName("초기 재고 경쟁은 10→14→7 또는 10→7→14 순서로만 반영한다")
    void competingStockTargets() throws Exception {
        race(() -> updateStock(14), () -> updateStock(7));

        tx.executeWithoutResult(status -> {
            int last = products.getProductDetail(productId).availableStock();
            assertThat(last).isIn(7, 14);
            assertAdjustments(last == 7 ? 14 : 7, last);
        });
    }

    private void updateStock(int target) {
        var result = products.updateProduct(userId, productId, change(null, target));
        assertThat(result.availableStock()).isEqualTo(target);
    }

    // 준비를 마친 두 스레드에서 각각 서비스 프록시가 트랜잭션을 시작한다.
    private void race(Runnable first, Runnable second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = List.of(first, second).stream().map(action -> pool.submit((Callable<Void>) () -> {
                ready.countDown();
                assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                action.run();
                return null;
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertAll(futures.stream().map(future -> () -> future.get(20, TimeUnit.SECONDS)));
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
