package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.config.LoginProperties;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.CommonErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 로그인 비밀번호 비교의 동시 실행 제한을 확인한다. (#117)
 * BCrypt 대신 끝을 직접 정할 수 있는 가짜 비교를 써서, 비교가 겹치는 순간을 만든다.
 */
class LoginPasswordCheckerTest {

    private final ExecutorService executor = Executors.newFixedThreadPool(8);

    @AfterEach
    void shutDown() {
        executor.shutdownNow();
    }

    @Test
    @DisplayName("동시에 8건이 와도 비밀번호 비교는 제한값(2)만큼만 겹쳐 실행되고, 모두 차례대로 끝난다")
    void limitsConcurrentPasswordChecks() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger maxRunning = new AtomicInteger();
        PasswordEncoder slowEncoder = new BlockingEncoder(release, running, maxRunning);
        LoginPasswordChecker checker = new LoginPasswordChecker(slowEncoder, new LoginProperties(2, Duration.ofSeconds(10)));

        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(executor.submit(() -> checker.matches("raw", "encoded")));
        }
        waitUntil(() -> running.get() == 2);
        Thread.sleep(200); // 제한이 없다면 이 사이에 나머지 요청도 비교를 시작한다
        assertThat(running.get()).isEqualTo(2);

        release.countDown();
        for (Future<Boolean> result : results) {
            assertThat(result.get(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(maxRunning.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("차례를 기다리는 시간이 지나면 비교하지 않고 503 SERVICE_UNAVAILABLE로 돌려보낸다")
    void rejectsWhenWaitingTooLong() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger running = new AtomicInteger();
        PasswordEncoder slowEncoder = new BlockingEncoder(release, running, new AtomicInteger());
        LoginPasswordChecker checker = new LoginPasswordChecker(slowEncoder, new LoginProperties(1, Duration.ofMillis(100)));

        Future<Boolean> first = executor.submit(() -> checker.matches("raw", "encoded"));
        waitUntil(() -> running.get() == 1);

        assertThatThrownBy(() -> checker.matches("raw", "encoded"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(CommonErrorCode.SERVICE_UNAVAILABLE);

        release.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("비교 중 예외가 나도 차례를 돌려줘 다음 로그인이 막히지 않는다")
    void releasesPermitWhenEncoderFails() {
        PasswordEncoder failingEncoder = mock(PasswordEncoder.class);
        when(failingEncoder.matches(anyString(), anyString()))
                .thenThrow(new IllegalArgumentException("잘못된 해시"))
                .thenReturn(false);
        LoginPasswordChecker checker = new LoginPasswordChecker(failingEncoder, new LoginProperties(1, Duration.ofMillis(100)));

        assertThatThrownBy(() -> checker.matches("raw", "broken")).isInstanceOf(IllegalArgumentException.class);
        assertThat(checker.matches("raw", "encoded")).isFalse();
    }

    @Test
    @DisplayName("동시 실행 수가 1보다 작으면 서버가 뜰 때 바로 알린다")
    void rejectsInvalidLimit() {
        assertThatThrownBy(() -> new LoginPasswordChecker(mock(PasswordEncoder.class), new LoginProperties(0, Duration.ofSeconds(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("조건을 5초 안에 만족하지 못했습니다.");
            }
            Thread.sleep(10);
        }
    }

    /** release가 열릴 때까지 비교를 끝내지 않는 가짜 인코더. 동시에 비교 중인 수를 센다. */
    private record BlockingEncoder(CountDownLatch release, AtomicInteger running, AtomicInteger maxRunning)
            implements PasswordEncoder {

        @Override
        public String encode(CharSequence rawPassword) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean matches(CharSequence rawPassword, String encodedPassword) {
            int now = running.incrementAndGet();
            maxRunning.accumulateAndGet(now, Math::max);
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("release를 기다리다 시간이 지났습니다.");
                }
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } finally {
                running.decrementAndGet();
            }
        }
    }
}
