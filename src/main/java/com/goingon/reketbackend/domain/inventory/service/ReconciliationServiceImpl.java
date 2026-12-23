package com.goingon.reketbackend.domain.inventory.service;

import com.goingon.reketbackend.domain.inventory.dto.QuotaMismatch;
import com.goingon.reketbackend.domain.inventory.dto.StockMismatch;
import com.goingon.reketbackend.domain.inventory.mapper.ReconciliationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** 각 조회가 SQL 한 문장이라 그 자체로 같은 시점을 본다. 그래서 트랜잭션으로 묶지 않는다. */
@Service
@RequiredArgsConstructor
public class ReconciliationServiceImpl implements ReconciliationService {

    private final ReconciliationMapper reconciliationMapper;

    @Override
    public List<Long> findProductIds(long afterProductId, int limit) {
        return reconciliationMapper.findProductIds(afterProductId, limit);
    }

    @Override
    public List<StockMismatch> findStockMismatches(List<Long> productIds) {
        return productIds.isEmpty() ? List.of() : reconciliationMapper.findStockMismatches(productIds);
    }

    @Override
    public List<QuotaMismatch> findQuotaMismatches(List<Long> productIds) {
        return productIds.isEmpty() ? List.of() : reconciliationMapper.findQuotaMismatches(productIds);
    }
}
