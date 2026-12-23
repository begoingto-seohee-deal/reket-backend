package com.goingon.reketbackend.domain.admission.service;

import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;
import com.goingon.reketbackend.domain.admission.exception.AdmissionErrorCode;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore;
import com.goingon.reketbackend.domain.admission.store.AdmissionQueueStore.QueueState;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class AdmissionServiceImpl implements AdmissionService {

    /** 판매가 끝나면 신규 주문이 없어 줄이 필요 없다. 종료 직후 조회·나가기 요청을 받을 여유만 둔다 */
    static final Duration KEY_RETENTION_AFTER_END = Duration.ofHours(1);

    private final AdmissionQueueStore queueStore;
    private final EventService eventService;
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
        long expireAt = period.endAt().plus(KEY_RETENTION_AFTER_END).atZone(clock.getZone()).toEpochSecond();
        return toResponse(queueStore.enter(eventId, userId, nowMillis(), expireAt));
    }

    @Override
    public AdmissionResponse getMyStatus(Long eventId, Long userId) {
        QueueState state = queueStore.status(eventId, userId, nowMillis());
        if (!state.isWaiting() && !state.isAdmitted()) {
            throw new BusinessException(AdmissionErrorCode.ADMISSION_NOT_ENTERED);
        }
        return toResponse(state);
    }

    @Override
    public void leave(Long eventId, Long userId) {
        queueStore.leave(eventId, userId);
    }

    private SalePeriod salePeriod(Long eventId, LocalDateTime now) {
        SalePeriod cached = onSalePeriods.get(eventId);
        if (cached != null) {
            if (!now.isBefore(cached.endAt())) {
                onSalePeriods.remove(eventId);   // 끝난 이벤트는 더 들고 있을 필요가 없다
            }
            return cached;
        }
        EventDetailResponse event = eventService.getEventDetail(eventId);   // 없으면 404 EVENT_NOT_FOUND
        SalePeriod period = new SalePeriod(event.getStartAt(), event.getEndAt());
        if (period.contains(now)) {
            onSalePeriods.put(eventId, period);
        }
        return period;
    }

    private long nowMillis() {
        return clock.instant().toEpochMilli();
    }

    private AdmissionResponse toResponse(QueueState state) {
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
