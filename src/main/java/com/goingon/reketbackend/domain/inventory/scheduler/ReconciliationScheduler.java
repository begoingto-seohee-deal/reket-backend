package com.goingon.reketbackend.domain.inventory.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

/** 재고·구매 한도 대사 Job을 주기적으로 실행한다. (#121) 읽기만 하므로 여러 서버에서 겹쳐 돌아도 데이터는 안전하다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReconciliationScheduler {

    private final JobOperator jobOperator;
    private final Job reconciliationJob;
    private final Clock clock;

    @Scheduled(cron = "${reket.reconciliation.cron:0 25 * * * *}")
    public void reconcile() {
        // 같은 파라미터로는 다시 실행할 수 없어 실행 시각을 넣는다
        JobParameters parameters = new JobParametersBuilder()
            .addLocalDateTime("runAt", LocalDateTime.now(clock))
            .toJobParameters();
        try {
            JobExecution execution = jobOperator.start(reconciliationJob, parameters);
            if (execution.getStatus() != BatchStatus.COMPLETED) {
                log.error("재고·한도 대사가 끝까지 실행되지 못함 status={}", execution.getStatus());
            }
        } catch (Exception e) {
            log.error("재고·한도 대사 실행 실패", e);
        }
    }
}
