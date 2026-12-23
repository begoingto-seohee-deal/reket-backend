package com.goingon.reketbackend.domain.inventory.batch;

import com.goingon.reketbackend.domain.inventory.service.ReconciliationService;
import org.springframework.batch.infrastructure.item.ItemReader;

import java.util.ArrayDeque;
import java.util.Queue;

/** 상품 ID를 페이지 단위로 가져와 하나씩 내준다. 읽던 위치를 기억하므로 Step 실행마다 새로 만든다(@StepScope). */
class ProductIdReader implements ItemReader<Long> {

    private final ReconciliationService reconciliationService;
    private final int pageSize;
    private final Queue<Long> page = new ArrayDeque<>();
    private long lastProductId;

    ProductIdReader(ReconciliationService reconciliationService, int pageSize) {
        this.reconciliationService = reconciliationService;
        this.pageSize = pageSize;
    }

    @Override
    public Long read() {
        if (page.isEmpty()) {
            page.addAll(reconciliationService.findProductIds(lastProductId, pageSize));
        }
        Long productId = page.poll();
        if (productId != null) {
            lastProductId = productId;
        }
        return productId; // null이면 Step이 끝난다
    }
}
