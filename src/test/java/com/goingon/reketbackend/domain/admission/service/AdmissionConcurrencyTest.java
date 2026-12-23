package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;
import com.goingon.reketbackend.domain.admission.entity.AdmissionStatus;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 접속 대기열 동시 진입 (5.7 ①, #103). 실제 Redis(Testcontainers)에서 여러 스레드가 한꺼번에 줄을 선다.
 * 이벤트 조회는 줄 동작과 무관해서 mock으로 판매 중인 이벤트를 돌려준다. 이벤트 ID는 테스트마다 새로 써서 키가 섞이지 않는다.
 */
// 줄 순번만 확인하는 테스트라 바로 입장되지 않게 최대 입장 인원을 0으로 둔다 (입장 처리는 AdmissionAdmitTest)
@SpringBootTest(properties = "reket.admission.max-admitted=0")
@Import(TestcontainersConfiguration.class)
class AdmissionConcurrencyTest {

    private static final AtomicLong EVENT_IDS = new AtomicLong(9_000_000);

    @Autowired
    private AdmissionService admissionService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private Clock clock;

    @MockitoBean
    private EventService eventService;

    private Long eventId;

    @BeforeEach
    void setUp() {
        eventId = EVENT_IDS.incrementAndGet();
        LocalDateTime now = LocalDateTime.now(clock);
        given(eventService.getEventDetail(eventId)).willReturn(EventDetailResponse.builder()
                .eventId(eventId)
                .startAt(now.minusHours(1))
                .endAt(now.plusHours(1))
                .build());
    }

    @Test
    @DisplayName("서로 다른 사용자 300명이 동시에 줄을 서면 순번이 1..300으로 중복·누락 없이 발급된다")
    void distinctUsersGetUniqueRanks() throws Exception {
        int users = 300;

        List<AdmissionResponse> responses = runConcurrently(users, i -> admissionService.enter(eventId, 1_000L + i));

        assertThat(responses).allMatch(response -> response.status() == AdmissionStatus.WAITING);
        // 응답 순번은 그 순간의 순번이라, 나중에 모두 조회해서 최종 순번을 확인한다
        List<Long> ranks = LongStream.range(0, users)
                .mapToObj(i -> admissionService.getMyStatus(eventId, 1_000L + i).rank())
                .sorted()
                .toList();
        assertThat(ranks).containsExactlyElementsOf(LongStream.rangeClosed(1, users).boxed().toList());
        assertThat(redisTemplate.opsForZSet().zCard(waitingKey())).isEqualTo(users);
        assertThat(redisTemplate.opsForValue().get(seqKey())).isEqualTo(String.valueOf(users));
    }

    @Test
    @DisplayName("같은 사용자가 동시에 50번 줄을 서도 자리는 하나이고 순서 번호도 한 번만 발급된다")
    void sameUserTakesOneSeat() throws Exception {
        List<AdmissionResponse> responses = runConcurrently(50, i -> admissionService.enter(eventId, 777L));

        assertThat(responses).allSatisfy(response -> {
            assertThat(response.rank()).isEqualTo(1L);
            assertThat(response.waitingCount()).isEqualTo(1L);
        });
        assertThat(redisTemplate.opsForZSet().zCard(waitingKey())).isEqualTo(1);
        assertThat(redisTemplate.opsForValue().get(seqKey())).isEqualTo("1");
    }

    @Test
    @DisplayName("판매 시작 정각처럼 저장된 판매 기간이 없을 때 100명이 동시에 줄을 서도 이벤트 조회(DB)는 한 번만 한다 (#104 리뷰)")
    void salePeriodIsLoadedOnceUnderBurst() throws Exception {
        Long burstEventId = EVENT_IDS.incrementAndGet();
        LocalDateTime now = LocalDateTime.now(clock);
        given(eventService.getEventDetail(burstEventId)).willAnswer(invocation -> {
            Thread.sleep(50);   // DB 조회 시간. 그동안 다른 요청이 몰려온다
            return EventDetailResponse.builder()
                    .eventId(burstEventId).startAt(now.minusHours(1)).endAt(now.plusHours(1)).build();
        });

        List<AdmissionResponse> responses = runConcurrently(100, i -> admissionService.enter(burstEventId, 5_000L + i));

        assertThat(responses).hasSize(100);
        verify(eventService, times(1)).getEventDetail(burstEventId);
    }

    @FunctionalInterface
    private interface IndexedTask {
        AdmissionResponse run(int index);
    }

    /** 모든 스레드를 준비시킨 뒤 한꺼번에 출발시킨다 */
    private List<AdmissionResponse> runConcurrently(int count, IndexedTask task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<AdmissionResponse>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<AdmissionResponse> callable = () -> {
                    start.await();
                    return task.run(index);
                };
                futures.add(executor.submit(callable));
            }
            start.countDown();
            List<AdmissionResponse> results = new ArrayList<>();
            for (Future<AdmissionResponse> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    private String waitingKey() {
        return "admission:{" + eventId + "}:waiting";
    }

    private String seqKey() {
        return "admission:{" + eventId + "}:seq";
    }
}
