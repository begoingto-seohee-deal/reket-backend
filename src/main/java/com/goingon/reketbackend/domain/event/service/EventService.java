package com.goingon.reketbackend.domain.event.service;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.EventSearchRequest;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.dto.response.EventListResponse;
import com.goingon.reketbackend.global.response.PageResponse;

public interface EventService {
    EventDetailResponse getEventDetail(Long eventId);
    Long createEvent(Long userId, CreateEventRequest request); //판매 이벤트 등록 후 생성된 이벤트 id 반환
    PageResponse<EventListResponse> searchEvents(EventSearchRequest request);
}
