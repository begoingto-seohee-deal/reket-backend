package com.goingon.reketbackend.domain.admission.scheduler;

import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ScheduledFuture;

/**
 * 접속 대기열 입장 스케줄러 (5.7.4). 판매 중인 이벤트마다 빈자리만큼 대기자를 입장시킨다.
 * <p>
 * - 입장 처리는 Redis Lua 하나라서 서버가 여러 대여도, 실행이 겹쳐도 최대 인원을 넘기지 않는다.
 * - 이벤트 목록도 Redis에 있어 DB를 조회하지 않는다. Redis 장애로 실패하면 로그만 남기고 다음 주기에 다시 한다.
 * - 입장 만료 시각이 지난 자리 회수(5.7.6)와 이탈자 정리(5.7.7)도 같은 실행에서 한다.
 * <p>
 * <b>전용 스레드에서 돈다 (#106 리뷰).</b> {@code @Scheduled} 작업은 스레드 하나를 같이 써서, 주문 만료·배정이 오래 걸리면
 * 그동안 입장이 멈추고, 반대로 Redis가 느리면 입장 처리가 그 작업들을 밀어낸다. 그래서 {@code @Scheduled}를 쓰지 않고
 * 스레드를 직접 만든다. 스케줄러를 빈으로 등록하면 Spring Boot가 기본 스케줄러를 만들지 않아 다른 {@code @Scheduled}
 * 작업까지 이 스레드로 옮겨 오므로 빈으로 등록하지 않는다. 다른 스케줄러처럼 테스트에서는 꺼진다(reket.scheduling.enabled).
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "reket.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AdmissionScheduler implements SmartLifecycle {

    static final String THREAD_NAME_PREFIX = "admission-";

    private final AdmissionService admissionService;
    private final Duration admitDelay;
    private ThreadPoolTaskScheduler scheduler;
    private ScheduledFuture<?> task;

    public AdmissionScheduler(AdmissionService admissionService,
                              @Value("${reket.admission.admit-delay:PT1S}") Duration admitDelay) {
        this.admissionService = admissionService;
        this.admitDelay = admitDelay;
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(THREAD_NAME_PREFIX);
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(5);
        scheduler.initialize();
        task = scheduler.scheduleWithFixedDelay(this::admit, admitDelay);
    }

    @Override
    public synchronized void stop() {
        if (task != null) {
            task.cancel(false);
            task = null;
        }
        if (scheduler != null) {
            scheduler.shutdown();
            scheduler = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return task != null;
    }

    /** 예외가 나도 다음 주기는 계속 돈다 */
    void admit() {
        try {
            admissionService.admitOngoingEvents();
        } catch (RuntimeException e) {
            log.error("접속 대기열 입장 처리 실패", e);
        }
    }
}
