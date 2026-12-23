package com.goingon.reketbackend.domain.admission.scheduler;

import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 입장 스케줄러는 전용 스레드에서 돈다 (#106 리뷰). 다른 @Scheduled 작업과 스레드를 같이 쓰지 않는다.
 */
class AdmissionSchedulerTest {

    private AdmissionScheduler scheduler;

    @AfterEach
    void tearDown() {
        if (scheduler != null) {
            scheduler.stop();
        }
    }

    @Test
    @DisplayName("입장 처리는 admission- 전용 스레드에서 주기마다 돈다")
    void runsOnDedicatedThread() throws Exception {
        CopyOnWriteArrayList<String> threadNames = new CopyOnWriteArrayList<>();
        CountDownLatch ranTwice = new CountDownLatch(2);
        AdmissionService service = new FakeAdmissionService(() -> {
            threadNames.add(Thread.currentThread().getName());
            ranTwice.countDown();
        });
        scheduler = new AdmissionScheduler(service, Duration.ofMillis(20));

        scheduler.start();

        assertThat(ranTwice.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(threadNames).allMatch(name -> name.startsWith(AdmissionScheduler.THREAD_NAME_PREFIX));
        assertThat(scheduler.isRunning()).isTrue();
    }

    @Test
    @DisplayName("입장 처리에서 예외가 나도(예: Redis 장애) 다음 주기는 계속 돈다")
    void keepsRunningAfterFailure() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch recovered = new CountDownLatch(1);
        AdmissionService service = new FakeAdmissionService(() -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("Redis 응답 없음");
            }
            recovered.countDown();
        });
        scheduler = new AdmissionScheduler(service, Duration.ofMillis(20));

        scheduler.start();

        assertThat(recovered.await(2, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("멈추면 더 이상 입장 처리를 하지 않는다")
    void stopCancels() {
        AdmissionService service = mock(AdmissionService.class);
        scheduler = new AdmissionScheduler(service, Duration.ofMillis(20));
        scheduler.start();

        scheduler.stop();

        assertThat(scheduler.isRunning()).isFalse();
        // 멈춘 뒤 200ms 동안 새로 불리지 않는다 (멈추기 직전에 시작된 한 번까지만 허용)
        verify(service, after(200).atMost(1)).admitOngoingEvents();
    }

    /** 입장 처리만 바꿔 끼우는 가짜 서비스 */
    private record FakeAdmissionService(Runnable onAdmit) implements AdmissionService {

        @Override
        public com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse enter(Long eventId, Long userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse getMyStatus(Long eventId, Long userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void leave(Long eventId, Long userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void validateAdmission(Long eventId, Long userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void admitOngoingEvents() {
            onAdmit.run();
        }
    }
}
