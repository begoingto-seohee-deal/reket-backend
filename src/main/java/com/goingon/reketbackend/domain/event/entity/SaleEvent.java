package com.goingon.reketbackend.domain.event.entity;

import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SaleEvent {
    private Long eventId;
    private Long storeId;
    private String title;
    private String description;
    private String imageUrl;

    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private LocalDateTime allocationEndAt;
    private LocalDateTime cancelDeadlineAt;

    private Boolean isDeleted;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // 판매 이벤트 등록에 필요한 데이터만 전달받는 생성자
    @Builder
    private SaleEvent(
        Long storeId,
        String title,
        String description,
        String imageUrl,
        LocalDateTime startAt,
        LocalDateTime endAt,
        LocalDateTime cancelDeadlineAt,
        LocalDateTime allocationEndAt
    ) {
        this.storeId = storeId;
        this.title = title;
        this.description = description;
        this.imageUrl = imageUrl;
        this.startAt = startAt;
        this.endAt = endAt;
        this.cancelDeadlineAt = cancelDeadlineAt;
        this.allocationEndAt = allocationEndAt;
    }
}
