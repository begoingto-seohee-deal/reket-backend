package com.goingon.reketbackend.domain.event.controller;

import com.goingon.reketbackend.domain.event.dto.request.CreateEventRequest;
import com.goingon.reketbackend.domain.event.dto.request.EventSearchRequest;
import com.goingon.reketbackend.domain.event.dto.request.UpdateEventRequest;
import com.goingon.reketbackend.domain.event.dto.response.EventDetailResponse;
import com.goingon.reketbackend.domain.event.dto.response.EventListResponse;
import com.goingon.reketbackend.domain.event.service.EventService;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import static com.goingon.reketbackend.global.response.ApiResponse.ok;


@RestController
@RequestMapping("/api/v1/events")
@RequiredArgsConstructor
public class EventController {
    private final EventService eventService;

    @GetMapping("/{eventId}")
    public ApiResponse<EventDetailResponse> getEventDetail(@PathVariable("eventId") Long eventId) {
        EventDetailResponse response = eventService.getEventDetail(eventId);

        return ok(response);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Long> createEvent(
        //현재 인증된 사용자 정보 가져오기
        @AuthenticationPrincipal Long userId,
        @Valid @RequestBody CreateEventRequest request
    ) {
        // 1. Service에서 판매 이벤트 등록 후 생성된 PK 반환
        Long eventId = eventService.createEvent(userId, request);

        // 2. 생성된 이벤트 ID를 공통 응답 객체에 담아 반환
        return ok(eventId);
    }

    @PatchMapping("/{eventId}")
    public ApiResponse<EventDetailResponse> updateEvent(
        @AuthenticationPrincipal Long userId,
        @PathVariable("eventId") Long eventId,
        @Valid @RequestBody UpdateEventRequest request
    ) {
        return ok(eventService.updateEvent(userId, eventId, request));
    }

    @DeleteMapping("/{eventId}")
    public ApiResponse<Void> deleteEvent(
        @AuthenticationPrincipal Long userId,
        @PathVariable("eventId") Long eventId
    ) {
        eventService.deleteEvent(userId, eventId);
        return ok();
    }

    @GetMapping
    public ApiResponse<PageResponse<EventListResponse>> searchEvents(
        @Valid @ModelAttribute EventSearchRequest request
        ){
        PageResponse<EventListResponse> response =
            eventService.searchEvents(request);

        return ok(response);
    }
}
