package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.EventSearchRequest;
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

@Service
@RequiredArgsConstructor
public class EventServiceImpl implements EventService {
    private final EventMapper eventMapper;
    private final Clock clock;
    private final StoreService storeService;

    @Override
    @Transactional(readOnly = true)
    public EventDetailResponse getEventDetail(Long eventId) {

        SaleEvent event = eventMapper
            .findDetailById(eventId)
            .orElseThrow(() -> new BusinessException(EventErrorCode.EVENT_NOT_FOUND));

        return EventDetailResponse.from(event);
    }

    @Override
    @Transactional
    public Long createEvent(Long userId, CreateEventRequest request) {
        // 1. 상점 존재 여부 및 소유권 검증
        // 존재하지 않는 상점 → 404
        // 다른 사용자의 상점 → 403
        storeService.validateOwner(request.storeId(), userId);
        validateEventPeriod(request);
        SaleEvent event = request.toEntity();
        eventMapper.insert(event);

        return event.getEventId();
    }


    // 판매 기간 검증
    private void validateEventPeriod(CreateEventRequest request) {
        if (!request.startAt().isBefore(request.endAt())
            || request.endAt().isAfter(request.cancelDeadlineAt())
            || request.cancelDeadlineAt().isAfter(request.allocationEndAt())) {

            throw new BusinessException(
                EventErrorCode.INVALID_EVENT_PERIOD
            );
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


}
