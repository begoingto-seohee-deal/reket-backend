package com.goingon.reketbackend.domain.admission.scheduler;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 스케줄러를 켠 실제 앱 구성에서 입장 스케줄러가 전용 스레드를 쓰고, 다른 @Scheduled 작업은 Spring Boot 기본 스케줄러에
 * 그대로 남는지 확인한다 (#106 리뷰: 스케줄러 빈을 추가하면 기본 스케줄러가 만들어지지 않을 수 있음).
 */
@SpringBootTest(properties = "reket.scheduling.enabled=true")
@Import(TestcontainersConfiguration.class)
class AdmissionSchedulerWiringTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private AdmissionScheduler admissionScheduler;

    @Test
    @DisplayName("입장 스케줄러는 돌고 있고, TaskScheduler 빈은 기본 스케줄러 하나뿐이며 입장용 스레드가 아니다")
    void defaultSchedulerIsKept() {
        assertThat(admissionScheduler.isRunning()).isTrue();

        assertThat(context.getBeansOfType(TaskScheduler.class)).hasSize(1);
        TaskScheduler defaultScheduler = context.getBean(TaskScheduler.class);
        assertThat(defaultScheduler).isInstanceOf(ThreadPoolTaskScheduler.class);
        assertThat(((ThreadPoolTaskScheduler) defaultScheduler).getThreadNamePrefix())
                .isNotEqualTo(AdmissionScheduler.THREAD_NAME_PREFIX);
    }
}
