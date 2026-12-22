package com.goingon.reketbackend.domain.product.support;

import com.goingon.reketbackend.domain.inventory.support.InventoryQuotaFixture;
import com.goingon.reketbackend.domain.product.dto.request.CreateProductRequest;
import com.goingon.reketbackend.domain.product.dto.request.UpdateProductRequest;
import com.goingon.reketbackend.domain.product.service.ProductService;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public abstract class ProductFixture extends InventoryQuotaFixture {

    protected static final CreateProductRequest CREATE =
        new CreateProductRequest("빵", "설명", "img", 1200L, 3, 10);
    protected ProductService products;

    @BeforeEach
    void beforeSale(@Autowired ProductService products) {
        this.products = products;
        tx.executeWithoutResult(status -> {
            jdbc.update("""
                UPDATE sale_events SET start_at = '2099-01-01', end_at = '2099-01-03',
                    cancel_deadline_at = '2099-01-02', allocation_end_at = '2099-01-04'
                WHERE event_id = ?
                """, eventId);
            stock(productId, 10, 0, 0, 0);
        });
    }

    protected UpdateProductRequest change(String name, Integer quantity) {
        return new UpdateProductRequest(name, null, null, null, null, quantity);
    }

    protected boolean deleted() {
        return jdbc.queryForObject("SELECT is_deleted FROM products WHERE product_id = ?", Boolean.class, productId);
    }

    protected void assertAdjustments(int... targets) {
        List<String> keys = jdbc.queryForList("""
            SELECT movement_key FROM inventory_histories
            WHERE product_id = ? AND event_type <> 'STOCK_INITIALIZED' ORDER BY history_id
            """, String.class, productId);
        assertThat(keys).hasSize(targets.length).doesNotHaveDuplicates();
        int previous = 10;
        for (int i = 0; i < targets.length; i++) {
            String key = keys.get(i);
            String prefix = "INIT_UPDATE:" + productId + ":";
            assertThat(key).startsWith(prefix);
            UUID uuid = UUID.fromString(key.substring(prefix.length()));
            assertThat(key).isEqualTo(prefix + uuid);
            int delta = targets[i] - previous;
            assertHistory(key, null, Math.abs(delta), delta > 0 ? null : "AVAILABLE",
                delta > 0 ? "AVAILABLE" : null, delta > 0 ? "INITIAL_STOCK_INCREASED" : "INITIAL_STOCK_DECREASED");
            previous = targets[i];
        }
        assertStock(previous, previous, 0, 0, 0);
    }
}
