package com.goingon.reketbackend.domain.notification.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 알림 실시간 전송(SSE) 전용 실행기 (#90).
 * <p>
 * 알림은 배정 트랜잭션이 커밋된 뒤 보낸다. 배정은 전용 스레드 2개에서 돌기 때문에(#84), 그 스레드에서 바로 보내면
 * 응답이 느린 연결 하나 때문에 다음 배정이 밀린다. 그래서 전송은 이 실행기로 넘긴다.
 * <p>
 * 큐가 넘치면 그 알림의 실시간 전송만 버린다. 알림은 DB에 저장돼 있어 목록·재연결(Last-Event-ID)·안 읽은 개수로 확인된다.
 * 테스트는 {@code reket.notification.push-async=false}로 같은 스레드에서 보내, 커밋 직후 전송을 바로 확인한다.
 */
@Configuration
public class NotificationExecutorConfig {

    public static final String NOTIFICATION_PUSH_EXECUTOR = "notificationPushExecutor";

    /** 전송은 짧은 쓰기라 스레드는 적게, 느린 연결이 있어도 큐에서 기다리게 한다. */
    static final int THREADS = 2;
    static final int QUEUE_CAPACITY = 10_000;

    /**
     * defaultCandidate = false: 이름(@Qualifier)으로만 주입된다. 이 빈이 있어도 Spring Boot 기본
     * applicationTaskExecutor가 그대로 만들어져, 다른 곳의 @Async 등이 이 스레드를 같이 쓰지 않는다. (#84 리뷰)
     */
    @Bean(name = NOTIFICATION_PUSH_EXECUTOR, defaultCandidate = false)
    public TaskExecutor notificationPushExecutor(@Value("${reket.notification.push-async:true}") boolean async) {
        if (!async) {
            return new SyncTaskExecutor();
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(THREADS);
        executor.setMaxPoolSize(THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("notification-push-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        return executor;
    }
}
