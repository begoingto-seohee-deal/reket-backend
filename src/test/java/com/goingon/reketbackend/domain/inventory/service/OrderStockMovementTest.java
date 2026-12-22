package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.exception.InventoryErrorCode;
import com.goingon.reketbackend.domain.inventory.service.InventoryService.OrderReturnReason;
import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.quota.exception.QuotaErrorCode;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.IllegalTransactionStateException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 주문용 재고·한도 이동 메서드의 경계와 실패 케이스.
 */
class OrderStockMovementTest extends InventoryQuotaFixture {

    private long orderId;
    private long orderItemId;

    @BeforeEach
    void insertOrder() {
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO orders (user_id, event_id, order_type, total_price, reserved_at, expires_at, idempotency_key)
                VALUES (?, ?, 'FIRST_COME', 1000, '2026-01-01 10:00:00', '2026-01-01 10:10:00', 'movement-test')
                """, userId, eventId);
            orderId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            jdbc.update("""
                INSERT INTO order_items (order_id, product_id, product_name, quantity, unit_price)
                VALUES (?, ?, '상품', 1, 1000)""", orderId, productId);
            orderItemId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        });
    }

    @AfterEach
    void removeOrder() {
        jdbc.update("DELETE FROM inventory_histories WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM order_items WHERE order_id = ?", orderId);
        jdbc.update("DELETE FROM orders WHERE order_id = ?", orderId);
    }

    @Test
    @DisplayName("판매 가능 재고만 임시 확보하고, pending 재고가 있어도 부족하면 거절한다")
    void reserveUsesOnlyAvailable() {
        stock(productId, 1, 0, 0, 5);

        assertRejected(InventoryErrorCode.INSUFFICIENT_STOCK, () -> inventory.reserveForOrder(productId, orderId, orderItemId, 2));
        inTx(() -> inventory.reserveForOrder(productId, orderId, orderItemId, 1));

        assertStock(6, 0, 1, 0, 5);
        assertHistory("ORDER_HOLD:" + orderItemId, null, 1, "AVAILABLE", "HOLD", "ORDER_RESERVED");
    }

    @Test
    @DisplayName("같은 주문 상품의 재고 이동은 한 번만 기록된다")
    void duplicateMovementRejected() {
        stock(productId, 5, 0, 0, 0);
        inTx(() -> inventory.reserveForOrder(productId, orderId, orderItemId, 1));

        assertRejected(InventoryErrorCode.DUPLICATE_STOCK_MOVEMENT,
            () -> inventory.reserveForOrder(productId, orderId, orderItemId, 1));
        assertStock(5, 4, 1, 0, 0);
    }

    @Test
    @DisplayName("확정·반환은 해당 상태 재고가 부족하면 거절하고, 반환 재고는 pending으로 간다")
    void confirmAndReturn() {
        stock(productId, 0, 1, 1, 0);

        assertRejected(InventoryErrorCode.INSUFFICIENT_HOLD_STOCK,
            () -> inventory.confirmOrderHold(productId, orderId, orderItemId, 2));
        assertRejected(InventoryErrorCode.INSUFFICIENT_CONFIRMED_STOCK,
            () -> inventory.returnOrderToPending(productId, orderId, orderItemId, 2, OrderReturnReason.CANCELLED_CONFIRMED));

        inTx(() -> inventory.returnOrderToPending(productId, orderId, orderItemId, 1, OrderReturnReason.EXPIRED));
        assertStock(2, 0, 0, 1, 1);
        assertHistory("ORDER_EXPIRE:" + orderItemId, null, 1, "HOLD", "PENDING", "ORDER_EXPIRED");
    }

    @Test
    @DisplayName("트랜잭션 밖에서는 주문 재고 이동을 호출할 수 없다")
    void requiresTransaction() {
        stock(productId, 5, 0, 0, 0);
        assertThrows(IllegalTransactionStateException.class,
            () -> inventory.reserveForOrder(productId, orderId, orderItemId, 1));
    }

    @Test
    @DisplayName("한도: 잠금 읽기 잔여 수량, 임시 확보 한도 초과 거절, 확정·확정 취소")
    void quotaMovements() {
        seedQuota(2, 1, 1);

        assertThat(remaining()).isEqualTo(1);
        assertRejected(QuotaErrorCode.PURCHASE_LIMIT_EXCEEDED, () -> quota.addHeld(productId, userId, 2));
        inTx(() -> quota.addHeld(productId, userId, 1));
        assertQuota(2, 2, 1);

        inTx(() -> quota.moveHeldToConfirmed(productId, userId, 2));
        assertQuota(4, 0, 1);
        assertRejected(QuotaErrorCode.INSUFFICIENT_HELD_QUANTITY, () -> quota.moveHeldToConfirmed(productId, userId, 1));

        inTx(() -> quota.releaseConfirmed(productId, userId, 4));
        assertQuota(0, 0, 1);
        assertRejected(QuotaErrorCode.INSUFFICIENT_CONFIRMED_QUANTITY, () -> quota.releaseConfirmed(productId, userId, 1));
    }

    @Test
    @DisplayName("한도 행이 없으면 만들고 상품 한도 전체를 잔여로 본다")
    void lockAndGetRemainingCreatesRow() {
        assertThat(remaining()).isEqualTo(5);
        assertThat(quotaCount()).isOne();
    }

    private int remaining() {
        Integer value = tx.execute(status -> quota.lockAndGetRemaining(productId, userId));
        return value == null ? -1 : value;
    }

    private void inTx(Runnable action) {
        tx.executeWithoutResult(status -> action.run());
    }

    private void assertRejected(ErrorCode code, Runnable action) {
        BusinessException ex = assertThrows(BusinessException.class, () -> inTx(action));
        assertThat(ex.getErrorCode()).isEqualTo(code);
    }
}
