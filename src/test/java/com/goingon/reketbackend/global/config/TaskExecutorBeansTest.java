package com.goingon.reketbackend.global.config;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.allocation.config.AllocationExecutorConfig;
import com.goingon.reketbackend.domain.notification.config.NotificationExecutorConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 도메인 전용 실행기(배정·알림 전송)를 등록해도 Spring Boot 기본 applicationTaskExecutor가 그대로 만들어지는지 확인한다.
 * 전용 실행기는 defaultCandidate = false라 이름으로만 주입된다. (#84 리뷰, #90)
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TaskExecutorBeansTest {

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("기본 applicationTaskExecutor가 있고, 배정·알림 전송 실행기와 서로 다른 빈이다")
    void defaultExecutorStillExists() {
        assertThat(context.containsBean("applicationTaskExecutor")).isTrue();
        Object defaultExecutor = context.getBean("applicationTaskExecutor");
        assertThat(defaultExecutor)
                .isNotSameAs(context.getBean(AllocationExecutorConfig.ALLOCATION_EXECUTOR))
                .isNotSameAs(context.getBean(NotificationExecutorConfig.NOTIFICATION_PUSH_EXECUTOR));
    }
}
