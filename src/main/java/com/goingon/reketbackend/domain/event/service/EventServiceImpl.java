package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.EventSearchRequest;
import com.goingon.reketbackend.domain.event.dto.request.UpdateEventRequest;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.dto.response.EventListResponse;
import com.goingon.reketbackend.domain.event.entity.SaleEvent;
import com.goingon.reketbackend.domain.event.exception.EventErrorCode;
import com.goingon.reketbackend.domain.event.mapper.EventMapper;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static java.util.Objects.requireNonNullElse;

@Service
@RequiredArgsConstructor
public class EventServiceImpl implements EventService {
    private static final int MIN_LEAD_MINUTES = 10;

    private final EventMapper eventMapper;
    private final Clock clock;
    private final StoreService storeService;

    @Override
    @Transactional(readOnly = true)
    public EventDetailResponse getEventDetail(Long eventId) {
        return loadDetail(eventId);
    }

    @Override
    @Transactional
    public Long createEvent(Long userId, CreateEventRequest request) {
        // 1. 상점 존재 여부 및 소유권 검증
        // 존재하지 않는 상점 → 404
        // 다른 사용자의 상점 → 403
        storeService.validateOwner(request.storeId(), userId);
        validateEventPeriod(request.startAt(), request.endAt(), request.cancelDeadlineAt(), request.allocationEndAt());
        SaleEvent event = request.toEntity();
        eventMapper.insert(event);

        return event.getEventId();
    }


    @Override
    @Transactional
    public EventDetailResponse updateEvent(Long userId, Long eventId, UpdateEventRequest request) {
        if (!request.hasChanges()) {
            throw new BusinessException(EventErrorCode.EMPTY_EVENT_UPDATE);
        }

        SaleEvent event = lockOwnedEvent(userId, eventId);
        if (request.hasScheduleChanges()) {
            validateScheduleUpdate(event, request);
        }
        if (eventMapper.updateEvent(eventId, request) != 1) {
            throw new IllegalStateException("판매 이벤트 수정에 실패했습니다.");
        }
        return loadDetail(eventId);
    }

    @Override
    @Transactional
    public void deleteEvent(Long userId, Long eventId) {
        SaleEvent event = lockOwnedEvent(userId, eventId);
        if (event.getStartAt().isBefore(earliestAllowedStart())) {
            throw new BusinessException(EventErrorCode.EVENT_DELETE_RESTRICTED);
        }
        if (eventMapper.softDelete(eventId) != 1) {
            throw new IllegalStateException("판매 이벤트 삭제에 실패했습니다.");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<EventListResponse> searchEvents(EventSearchRequest request){
        LocalDateTime now = LocalDateTime.now(clock);
        //검색 조건에 맞는 이벤트 조회
        List<EventListResponse> events = eventMapper.findEvents(request,now);

        //전체 검색 결과 개수 조회
        long totalElements = eventMapper.countEvents(request, now);

        //공통 페이지 응답 객체로 반환

        return PageResponse.of(events, request.page(),request.size(),totalElements);
    }

    private EventDetailResponse loadDetail(Long eventId) {
        return eventMapper.findDetailById(eventId)
            .map(EventDetailResponse::from)
            .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));
    }

    private SaleEvent lockOwnedEvent(Long userId, Long eventId) {
        SaleEvent event = eventMapper.findByIdForUpdate(eventId)
            .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));
        storeService.validateOwner(event.getStoreId(), userId);
        return event;
    }

    private LocalDateTime earliestAllowedStart() {
        return LocalDateTime.now(clock).plusMinutes(MIN_LEAD_MINUTES);
    }

    private void validateScheduleUpdate(SaleEvent event, UpdateEventRequest request) {
        LocalDateTime earliestStart = earliestAllowedStart();
        if (event.getStartAt().isBefore(earliestStart)) {
            throw new BusinessException(EventErrorCode.EVENT_UPDATE_RESTRICTED);
        }
        if (request.startAt() != null && request.startAt().isBefore(earliestStart)) {
            throw new BusinessException(EventErrorCode.INVALID_EVENT_START_AT);
        }
        validateEventPeriod(
            requireNonNullElse(request.startAt(), event.getStartAt()),
            requireNonNullElse(request.endAt(), event.getEndAt()),
            requireNonNullElse(request.cancelDeadlineAt(), event.getCancelDeadlineAt()),
            requireNonNullElse(request.allocationEndAt(), event.getAllocationEndAt())
        );
    }

    private void validateEventPeriod(LocalDateTime startAt, LocalDateTime endAt,
                                     LocalDateTime cancelDeadlineAt, LocalDateTime allocationEndAt) {
        if (!startAt.isBefore(endAt) || endAt.isAfter(cancelDeadlineAt)
            || cancelDeadlineAt.isAfter(allocationEndAt)) {
            throw new BusinessException(EventErrorCode.INVALID_EVENT_PERIOD);
        }
    }
}
