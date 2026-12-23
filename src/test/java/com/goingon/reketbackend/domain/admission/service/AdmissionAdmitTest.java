package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;
import com.goingon.reketbackend.domain.admission.entity.AdmissionStatus;
import com.goingon.reketbackend.domain.admission.exception.AdmissionErrorCode;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

/**
 * 접속 대기열 입장 처리 (5.7 ②, #105). 실제 Redis(Testcontainers)에서 확인한다.
 * 최대 입장 인원을 3명으로 줄여 빈자리·만료·이탈을 작게 재현한다. 스케줄러는 테스트에서 꺼져 있어 입장 처리를 직접 부른다.
 * 입장 만료와 이탈은 시계를 돌리는 대신 Redis의 시각 점수를 과거로 바꿔 재현한다.
 */
@SpringBootTest(properties = {
        "reket.admission.max-admitted=3",
        "reket.admission.admitted-ttl=PT5M",
        "reket.admission.drop-after=PT90S"
})
@Import(TestcontainersConfiguration.class)
class AdmissionAdmitTest {

    private static final int MAX_ADMITTED = 3;
    private static final AtomicLong EVENT_IDS = new AtomicLong(8_000_000);
    private static final AtomicLong USER_IDS = new AtomicLong(100_000);

    @Autowired
    private AdmissionService admissionService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private Clock clock;

    @MockitoBean
    private EventService eventService;

    private Long eventId;
    private LocalDateTime saleEndAt;

    @BeforeEach
    void setUp() {
        eventId = onSaleEvent();
    }

    // ---- 줄 서기 즉시 입장 ----

    @Test
    @DisplayName("빈자리가 있으면 줄을 서자마자 입장하고, 입장 만료 시각은 지금 + 5분")
    void entersImmediatelyWhenSeatIsFree() {
        LocalDateTime before = LocalDateTime.now(clock);

        AdmissionResponse response = admissionService.enter(eventId, newUser());

        assertThat(response.status()).isEqualTo(AdmissionStatus.ADMITTED);
        assertThat(response.admittedUntil())
                .isAfterOrEqualTo(before.plusMinutes(5).minusSeconds(1))
                .isBeforeOrEqualTo(LocalDateTime.now(clock).plusMinutes(5));
    }

    @Test
    @DisplayName("최대 인원(3명)이 차면 다음 사람은 대기 1번이다")
    void waitsWhenFull() {
        enterUsers(MAX_ADMITTED);

        AdmissionResponse fourth = admissionService.enter(eventId, newUser());

        assertThat(fourth.status()).isEqualTo(AdmissionStatus.WAITING);
        assertThat(fourth.rank()).isEqualTo(1L);
        assertThat(activeCount()).isEqualTo(MAX_ADMITTED);
    }

    // ---- 입장 스케줄러 ----

    @Test
    @DisplayName("입장 만료 시각이 지나면 자리가 돌아오고, 입장 처리에서 대기 1번이 입장한다 (5.7.6)")
    void expiredAdmissionFreesSeat() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long waiter = newUser();
        admissionService.enter(eventId, waiter);

        expireAdmission(admitted.getFirst());
        admissionService.admitOngoingEvents();

        assertThat(admissionService.getMyStatus(eventId, waiter).status()).isEqualTo(AdmissionStatus.ADMITTED);
        assertThatThrownBy(() -> admissionService.getMyStatus(eventId, admitted.getFirst()))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(AdmissionErrorCode.ADMISSION_NOT_ENTERED);
        assertThat(activeCount()).isEqualTo(MAX_ADMITTED);
    }

    @Test
    @DisplayName("입장한 사람이 반납하면 다음 입장 처리에서 대기 1번이 입장한다")
    void leaveFreesSeat() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long waiter = newUser();
        admissionService.enter(eventId, waiter);

        admissionService.leave(eventId, admitted.getFirst());
        admissionService.admitOngoingEvents();

        assertThat(admissionService.getMyStatus(eventId, waiter).status()).isEqualTo(AdmissionStatus.ADMITTED);
    }

    @Test
    @DisplayName("자리가 없으면 입장 처리를 해도 대기자는 그대로 기다린다")
    void noSeatNoAdmission() {
        enterUsers(MAX_ADMITTED);
        Long waiter = newUser();
        admissionService.enter(eventId, waiter);

        admissionService.admitOngoingEvents();

        AdmissionResponse status = admissionService.getMyStatus(eventId, waiter);
        assertThat(status.status()).isEqualTo(AdmissionStatus.WAITING);
        assertThat(status.rank()).isEqualTo(1L);
    }

    @Test
    @DisplayName("90초를 넘게 순번 조회가 없던 대기자는 차례가 와도 건너뛰고 줄에서 빠진다 (5.7.7)")
    void staleWaiterIsDropped() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long gone = newUser();
        Long stillHere = newUser();
        admissionService.enter(eventId, gone);
        admissionService.enter(eventId, stillHere);
        markLastSeen(gone, Duration.ofSeconds(91));   // 91초 전이 마지막 확인

        admissionService.leave(eventId, admitted.getFirst());   // 자리 하나
        admissionService.admitOngoingEvents();

        assertThat(admissionService.getMyStatus(eventId, stillHere).status()).isEqualTo(AdmissionStatus.ADMITTED);
        assertThatThrownBy(() -> admissionService.getMyStatus(eventId, gone))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(AdmissionErrorCode.ADMISSION_NOT_ENTERED);
    }

    @Test
    @DisplayName("순번을 계속 조회한 대기자는 이탈로 보지 않는다")
    void activeWaiterIsKept() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long waiter = newUser();
        admissionService.enter(eventId, waiter);
        markLastSeen(waiter, Duration.ofSeconds(91));
        admissionService.getMyStatus(eventId, waiter);   // 조회하면 마지막 확인 시각이 지금으로 갱신된다

        admissionService.leave(eventId, admitted.getFirst());
        admissionService.admitOngoingEvents();

        assertThat(admissionService.getMyStatus(eventId, waiter).status()).isEqualTo(AdmissionStatus.ADMITTED);
    }

    @Test
    @DisplayName("이탈한 사람이 다시 줄을 서면 맨 뒤로 간다")
    void droppedUserReEntersAtBack() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long gone = newUser();
        Long other = newUser();
        admissionService.enter(eventId, gone);
        admissionService.enter(eventId, other);
        markLastSeen(gone, Duration.ofMinutes(2));
        markLastSeen(other, Duration.ofMinutes(2));
        admissionService.leave(eventId, admitted.getFirst());
        admissionService.admitOngoingEvents();   // 둘 다 이탈
        Long newcomer = newUser();
        admissionService.enter(eventId, newcomer);   // 빈자리 하나라 바로 입장

        AdmissionResponse again = admissionService.enter(eventId, gone);

        assertThat(again.status()).isEqualTo(AdmissionStatus.WAITING);
        assertThat(again.rank()).isEqualTo(1L);
    }

    @Test
    @DisplayName("판매가 끝난 이벤트는 입장시키지 않고, 입장 처리 대상 목록에서도 빠진다")
    void endedEventIsNotAdmitted() {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        Long waiter = newUser();
        admissionService.enter(eventId, waiter);
        admissionService.leave(eventId, admitted.getFirst());
        // 판매 종료 시각이 지난 것으로 바꾼다
        redisTemplate.opsForZSet().add("admission:events", eventId.toString(), clock.instant().toEpochMilli() - 1);

        admissionService.admitOngoingEvents();

        assertThat(admissionService.getMyStatus(eventId, waiter).status()).isEqualTo(AdmissionStatus.WAITING);
        assertThat(redisTemplate.opsForZSet().score("admission:events", eventId.toString())).isNull();
    }

    @Test
    @DisplayName("입장 목록 키도 판매 종료 1시간 뒤에 만료된다")
    void activeKeyExpiresWithOtherKeys() {
        admissionService.enter(eventId, newUser());

        long expected = Duration.between(LocalDateTime.now(clock), saleEndAt.plusHours(1)).toSeconds();
        Long ttl = redisTemplate.getExpire(activeKey(), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(expected - 60, expected);
    }

    // ---- 동시성 ----

    @Test
    @DisplayName("100명이 동시에 줄을 서고 입장 처리가 동시에 돌아도 입장 인원은 최대 3명이고, 나머지는 빠짐없이 대기한다")
    void concurrentEntersNeverExceedMax() throws Exception {
        int users = 100;
        List<Long> userIds = new ArrayList<>();
        for (int i = 0; i < users; i++) {
            userIds.add(newUser());
        }

        List<Runnable> tasks = new ArrayList<>();
        for (Long userId : userIds) {
            tasks.add(() -> admissionService.enter(eventId, userId));
        }
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> admissionService.admitOngoingEvents());
        }
        runConcurrently(tasks);

        assertThat(activeCount()).isEqualTo(MAX_ADMITTED);
        assertThat(redisTemplate.opsForZSet().zCard(waitingKey())).isEqualTo(users - MAX_ADMITTED);
    }

    @Test
    @DisplayName("자리가 계속 비는 중에 입장 처리를 여러 스레드에서 동시에 돌려도 입장 인원은 최대 3명을 넘지 않는다")
    void concurrentAdmitsWithChurnNeverExceedMax() throws Exception {
        List<Long> admitted = enterUsers(MAX_ADMITTED);
        for (int i = 0; i < 50; i++) {
            admissionService.enter(eventId, newUser());
        }

        List<Runnable> tasks = new ArrayList<>();
        for (Long userId : admitted) {
            tasks.add(() -> admissionService.leave(eventId, userId));
        }
        for (int i = 0; i < 40; i++) {
            tasks.add(() -> admissionService.admitOngoingEvents());
        }
        runConcurrently(tasks);

        assertThat(activeCount()).isEqualTo(MAX_ADMITTED);
        assertThat(redisTemplate.opsForZSet().zCard(waitingKey())).isEqualTo(50 - MAX_ADMITTED);
    }

    // ---- 도우미 ----

    private Long onSaleEvent() {
        Long id = EVENT_IDS.incrementAndGet();
        LocalDateTime now = LocalDateTime.now(clock);
        saleEndAt = now.plusHours(2);
        given(eventService.getEventDetail(id)).willReturn(EventDetailResponse.builder()
                .eventId(id)
                .startAt(now.minusHours(1))
                .endAt(saleEndAt)
                .build());
        return id;
    }

    private List<Long> enterUsers(int count) {
        List<Long> userIds = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Long userId = newUser();
            admissionService.enter(eventId, userId);
            userIds.add(userId);
        }
        return userIds;
    }

    private Long newUser() {
        return USER_IDS.incrementAndGet();
    }

    private void expireAdmission(Long userId) {
        redisTemplate.opsForZSet().add(activeKey(), userId.toString(), clock.instant().toEpochMilli() - 1);
    }

    private void markLastSeen(Long userId, Duration ago) {
        redisTemplate.opsForZSet().add(seenKey(), userId.toString(), clock.instant().toEpochMilli() - ago.toMillis());
    }

    private long activeCount() {
        return redisTemplate.opsForZSet().count(activeKey(), clock.instant().toEpochMilli(), Double.POSITIVE_INFINITY);
    }

    private String waitingKey() {
        return "admission:{" + eventId + "}:waiting";
    }

    private String activeKey() {
        return "admission:{" + eventId + "}:active";
    }

    private String seenKey() {
        return "admission:{" + eventId + "}:seen";
    }

    /** 모든 작업을 준비시킨 뒤 한꺼번에 출발시킨다 */
    private void runConcurrently(List<Runnable> tasks) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(32);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (Runnable task : tasks) {
                futures.add(executor.submit(() -> {
                    start.await();
                    task.run();
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
