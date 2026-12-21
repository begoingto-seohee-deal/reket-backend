package com.goingon.reketbackend.domain.product.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.mapper.InventoryHistoryMapper;
import com.goingon.reketbackend.domain.product.support.ProductFixture;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Import(ProductRollbackTest.DuplicateHistory.class)
class ProductRollbackTest extends ProductFixture {

    // 이 테스트 컨텍스트에서만 동일한 키로 실제 이력 INSERT를 한 번 더 실행한다.
    @Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
    static class DuplicateHistory implements Interceptor {
        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var statement = (MappedStatement) invocation.getArgs()[0];
            if (statement.getId().equals(InventoryHistoryMapper.class.getName() + ".insert")) {
                assertThat(invocation.proceed()).isEqualTo(1);
            }
            return invocation.proceed();
        }
    }

    @Test
    @DisplayName("초기 이력 키 충돌 시 상품·재고·첫 이력 INSERT가 모두 롤백된다")
    void rollbackCreate() {
        var error = assertThrows(BusinessException.class, () -> products.createProduct(userId, eventId, CREATE));

        assertThat(error.getErrorCode()).isEqualTo(InventoryErrorCode.DUPLICATE_STOCK_MOVEMENT);
        tx.executeWithoutResult(status -> {
            assertThat(jdbc.queryForList("SELECT product_id FROM products WHERE event_id = ?", Long.class, eventId))
                .containsExactly(productId);
            assertStock(10, 10, 0, 0, 0);
            assertThat(historyCount()).isZero();
        });
    }

    @Test
    @DisplayName("수정 이력 키 충돌 시 상품명·재고 변경과 첫 이력 INSERT가 모두 롤백된다")
    void rollbackUpdate() {
        var before = products.getProductDetail(productId);

        var error = assertThrows(BusinessException.class,
            () -> products.updateProduct(userId, productId, change("변경", 20)));

        assertThat(error.getErrorCode()).isEqualTo(InventoryErrorCode.DUPLICATE_STOCK_MOVEMENT);
        tx.executeWithoutResult(status -> {
            assertThat(products.getProductDetail(productId)).isEqualTo(before);
            assertStock(10, 10, 0, 0, 0);
            assertThat(historyCount()).isZero();
        });
    }
}
