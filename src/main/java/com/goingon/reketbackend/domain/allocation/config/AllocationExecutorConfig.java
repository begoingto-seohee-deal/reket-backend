package com.goingon.reketbackend.domain.allocation.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 재고 반환 이벤트(주문 취소·배정 거절 등) 뒤 대기자 배정을 돌릴 실행기 (#80).
 * <p>
 * 배정을 요청 스레드에서 바로 하면, 그 요청이 첫 DB 연결을 아직 돌려주지 않은 채 배정용 두 번째 연결을 잡는다.
 * 요청이 풀 크기(기본 10)보다 많이 몰리면 서로 두 번째 연결을 기다리다 connection-timeout(3초)에 걸린다.
 * 그래서 배정은 전용 스레드에서 하고, 스레드 수를 연결 풀보다 작게 둬 배정이 연결을 다 쓰지 못하게 한다.
 * <p>
 * 큐가 차거나 실패한 배정은 PendingAllocationScheduler(1분)가 보류 재고를 다시 배정하므로 버려도 유실되지 않는다.
 * 테스트는 {@code reket.allocation.listener-async=false}로 같은 스레드에서 돌려, 커밋 직후 결과를 확인하는 기존 테스트를 그대로 둔다.
 */
@Configuration
public class AllocationExecutorConfig {

    public static final String ALLOCATION_EXECUTOR = "allocationExecutor";

    /** 연결 풀(10)보다 작게. 같은 상품은 재고 행 잠금으로 어차피 줄을 서므로 많이 둘 필요가 없다. */
    static final int THREADS = 2;
    /** 같은 상품은 한 번만 큐에 들어가므로(리스너에서 합침) 동시에 배정할 상품 수만큼이면 충분하다. */
    static final int QUEUE_CAPACITY = 1_000;

    /**
     * defaultCandidate = false: 이름(@Qualifier)으로만 주입된다. 이 빈이 있어도 Spring Boot 기본
     * applicationTaskExecutor가 그대로 만들어져, 나중에 @Async를 켜도 배정용 스레드를 같이 쓰지 않는다. (#84 리뷰)
     */
    @Bean(name = ALLOCATION_EXECUTOR, defaultCandidate = false)
    public TaskExecutor allocationExecutor(@Value("${reket.allocation.listener-async:true}") boolean async) {
        if (!async) {
            return new SyncTaskExecutor();
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(THREADS);
        executor.setMaxPoolSize(THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("allocation-");
        // 종료할 때 큐에 남은 배정을 잠깐 마무리한다. 못 끝낸 것은 다음 기동 후 보완 스케줄러가 한다.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
