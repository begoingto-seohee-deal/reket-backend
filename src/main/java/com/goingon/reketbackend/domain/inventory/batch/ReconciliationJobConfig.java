package com.goingon.reketbackend.domain.inventory.batch;

import com.goingon.reketbackend.domain.inventory.service.ReconciliationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 재고·구매 한도 대사 Job (WBS 8.13~8.15, #121). 상품을 100개씩 읽어 비교하고, 어긋난 것을 ERROR 로그로 남긴다.
 * 보류 재고(pending_stock)는 비교할 원본 데이터가 없어 대사하지 않는다.
 * 실행 이력은 메모리에만 둔다(spring-boot-starter-batch 기본값). 이력 저장·재시작에는 Spring Batch 테이블이 필요하다.
 */
@Slf4j
@Configuration
public class ReconciliationJobConfig {

    static final int CHUNK_SIZE = 100;

    @Bean
    public Job reconciliationJob(JobRepository jobRepository, Step stockReconciliationStep,
                                 Step quotaReconciliationStep) {
        return new JobBuilder("reconciliationJob", jobRepository)
            .start(stockReconciliationStep)
            .next(quotaReconciliationStep)
            .build();
    }

    @Bean
    @StepScope
    public ProductIdReader reconciliationProductIdReader(ReconciliationService reconciliationService) {
        return new ProductIdReader(reconciliationService, CHUNK_SIZE);
    }

    @Bean
    public Step stockReconciliationStep(JobRepository jobRepository, ProductIdReader reconciliationProductIdReader,
                                        ReconciliationService reconciliationService) {
        return new StepBuilder("stockReconciliationStep", jobRepository)
            .<Long, Long>chunk(CHUNK_SIZE)
            .reader(reconciliationProductIdReader)
            .writer(productIds -> reconciliationService.findStockMismatches(List.copyOf(productIds.getItems()))
                .forEach(mismatch -> log.error("재고 불일치 {}", mismatch)))
            .build();
    }

    @Bean
    public Step quotaReconciliationStep(JobRepository jobRepository, ProductIdReader reconciliationProductIdReader,
                                        ReconciliationService reconciliationService) {
        return new StepBuilder("quotaReconciliationStep", jobRepository)
            .<Long, Long>chunk(CHUNK_SIZE)
            .reader(reconciliationProductIdReader)
            .writer(productIds -> reconciliationService.findQuotaMismatches(List.copyOf(productIds.getItems()))
                .forEach(mismatch -> log.error("구매 한도 불일치 {}", mismatch)))
            .build();
    }
}
