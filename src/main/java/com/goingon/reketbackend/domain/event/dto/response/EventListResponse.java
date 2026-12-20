package com.goingon.reketbackend.domain.event.dto.response;


import com.goingon.reketbackend.domain.event.entity.EventStatus;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class EventListResponse {

    // 이벤트 정보
    private Long eventId;
    private String title;
    private String imageUrl;
    private LocalDateTime startAt;
    private LocalDateTime endAt;

    // 상점 정보
    private Long storeId;
    private String storeName;

    // 카테고리 정보
    private Integer categoryId;
    private String categoryName;

    // 판매 상태
    private EventStatus status;
}
