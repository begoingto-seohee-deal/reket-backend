package com.goingon.reketbackend.domain.event.dto.response;

import java.time.LocalDateTime;

import com.goingon.reketbackend.domain.event.entity.SaleEvent;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class EventDetailResponse {

    private Long eventId;
    private Long storeId;
    private String title;
    private String description;
    private String imageUrl;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private LocalDateTime allocationEndAt;
    private LocalDateTime cancelDeadlineAt;

    public static EventDetailResponse from(SaleEvent event) {
        return EventDetailResponse.builder()
                .eventId(event.getEventId())
                .storeId(event.getStoreId())
                .title(event.getTitle())
                .description(event.getDescription())
                .imageUrl(event.getImageUrl())
                .startAt(event.getStartAt())
                .endAt(event.getEndAt())
                .allocationEndAt(event.getAllocationEndAt())
                .cancelDeadlineAt(event.getCancelDeadlineAt())
                .build();
    }
}