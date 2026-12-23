package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.domain.admission.config.AdmissionProperties;
import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;
import com.goingon.reketbackend.domain.admission.exception.AdmissionErrorCode;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.AdmitResult;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.OngoingEvent;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.QueueState;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdmissionServiceImpl implements AdmissionService {

    /** 판매가 끝나면 신규 주문이 없어 줄이 필요 없다. 종료 직후 조회·나가기 요청을 받을 여유만 둔다 */
    static final Duration KEY_RETENTION_AFTER_END = Duration.ofHours(1);

    private final AdmissionQueueStore queueStore;
    private final EventService eventService;
    private final AdmissionProperties properties;
    private final Clock clock;

    /**
     * 판매 중인 이벤트의 판매 기간. 판매 시작 정각에 줄 서기 요청이 몰려도 이벤트 조회(DB)를 매번 하지 않으려고 둔다.
     * 판매 시작 10분 전부터는 일정 변경·삭제가 막혀서(#33) 판매가 시작된 뒤 저장한 기간은 바뀌지 않는다.
     * 판매 시작 전에는 저장하지 않는다(아직 일정이 바뀔 수 있음).
     */
    private final Map<Long, SalePeriod> onSalePeriods = new ConcurrentHashMap<>();

    @Override
    public AdmissionResponse enter(Long eventId, Long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        SalePeriod period = salePeriod(eventId, now);
        if (!period.contains(now)) {
            throw new BusinessException(AdmissionErrorCode.ADMISSION_NOT_ON_SALE);
        }
        long saleEndMillis = toMillis(period.endAt());
        long nowMillis = nowMillis();
        queueStore.registerEvent(eventId, saleEndMillis);
        QueueState state = queueStore.enter(eventId, userId, nowMillis, expireAt(saleEndMillis));

        // 빈자리가 있을 수 있으면 바로 입장시킨다. 사람이 적을 때 입장 스케줄러(1초)를 기다리지 않게
        if (state.isWaiting() && state.rank() <= properties.maxAdmitted()) {
            admit(eventId, saleEndMillis, nowMillis);
            // 그 사이 다른 탭에서 나가기를 누르면 줄에 없을 수 있다 (#106 리뷰)
            state = queueStore.status(eventId, userId, nowMillis);
        }
        return toResponse(state);
    }

    @Override
    public AdmissionResponse getMyStatus(Long eventId, Long userId) {
        return toResponse(queueStore.status(eventId, userId, nowMillis()));
    }

    @Override
    public void validateAdmission(Long eventId, Long userId) {
        if (!properties.enabled()) {
            return;
        }
        if (!queueStore.isAdmitted(eventId, userId, nowMillis())) {
            throw new BusinessException(AdmissionErrorCode.ADMISSION_REQUIRED);
        }
    }

    @Override
    public void leave(Long eventId, Long userId) {
        queueStore.leave(eventId, userId);
    }

    /**
     * 판매가 끝난 이벤트는 입장시키지 않는다(입장해도 주문할 수 없음). 이미 입장한 사람은 입장 만료까지 그대로 둔다.
     * 한 이벤트가 실패해도 다른 이벤트는 계속 처리한다.
     */
    @Override
    public void admitOngoingEvents() {
        long nowMillis = nowMillis();
        for (OngoingEvent event : queueStore.ongoingEvents(nowMillis)) {
            try {
                admit(event.eventId(), event.saleEndMillis(), nowMillis);
            } catch (RuntimeException e) {
                log.error("접속 대기열 입장 처리 실패 eventId={}", event.eventId(), e);
            }
        }
    }

    private void admit(Long eventId, long saleEndMillis, long nowMillis) {
        AdmitResult result = queueStore.admit(eventId, nowMillis,
                properties.maxAdmitted(),
                nowMillis + properties.admittedTtl().toMillis(),
                nowMillis - properties.dropAfter().toMillis(),
                properties.admitScanLimit(),
                expireAt(saleEndMillis));
        if (result.dropped() > 0) {
            log.info("접속 대기열 이탈 처리 eventId={}, 입장={}, 이탈={}", eventId, result.admitted(), result.dropped());
        }
    }

    /**
     * 판매 시작 정각처럼 아직 저장된 값이 없을 때 같은 이벤트 요청이 한꺼번에 와도 이벤트 조회(DB)는 한 번만 한다.
     * computeIfAbsent는 같은 키의 계산을 한 스레드만 하고 나머지는 결과를 기다린다 (#104 리뷰).
     * 판매 중이 아니면 저장하지 않으므로(null 반환) 조회한 값을 따로 받아 돌려준다.
     */
    private SalePeriod salePeriod(Long eventId, LocalDateTime now) {
        SalePeriod[] loaded = new SalePeriod[1];
        SalePeriod cached = onSalePeriods.computeIfAbsent(eventId, id -> {
            EventDetailResponse event = eventService.getEventDetail(id);   // 없으면 404 EVENT_NOT_FOUND
            loaded[0] = new SalePeriod(event.getStartAt(), event.getEndAt());
            return loaded[0].contains(now) ? loaded[0] : null;
        });
        if (cached == null) {
            return loaded[0];
        }
        if (!now.isBefore(cached.endAt())) {
            onSalePeriods.remove(eventId);   // 끝난 이벤트는 더 들고 있을 필요가 없다
        }
        return cached;
    }

    private long expireAt(long saleEndMillis) {
        return Instant.ofEpochMilli(saleEndMillis).plus(KEY_RETENTION_AFTER_END).getEpochSecond();
    }

    private long toMillis(LocalDateTime dateTime) {
        return dateTime.atZone(clock.getZone()).toInstant().toEpochMilli();
    }

    private long nowMillis() {
        return clock.instant().toEpochMilli();
    }

    /** 줄에도 입장 목록에도 없으면 404 ADMISSION_NOT_ENTERED (다시 줄을 서야 함) */
    private AdmissionResponse toResponse(QueueState state) {
        if (!state.isWaiting() && !state.isAdmitted()) {
            throw new BusinessException(AdmissionErrorCode.ADMISSION_NOT_ENTERED);
        }
        if (state.isAdmitted()) {
            LocalDateTime admittedUntil =
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(state.admittedUntilMillis()), clock.getZone());
            return AdmissionResponse.admitted(admittedUntil);
        }
        return AdmissionResponse.waiting(state.rank(), state.waitingCount());
    }

    /** 시작 시각 정각부터 판매 중, 종료 시각 정각부터 판매 끝 (대기 신청 #31과 같은 경계) */
    private record SalePeriod(LocalDateTime startAt, LocalDateTime endAt) {

        boolean contains(LocalDateTime now) {
            return !now.isBefore(startAt) && now.isBefore(endAt);
        }
    }
}
