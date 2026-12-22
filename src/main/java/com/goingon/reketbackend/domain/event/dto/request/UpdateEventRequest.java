package com.goingon.reketbackend.domain.event.dto.request;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public record UpdateEventRequest(
    @Pattern(regexp = "(?sU).*\\S.*", message = "제목은 공백일 수 없습니다.")
    @Size(max = 150, message = "제목은 150자 이하여야 합니다.")
    String title,

    String description,

    @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
    String imageUrl,

    LocalDateTime startAt,
    LocalDateTime endAt,
    LocalDateTime cancelDeadlineAt,
    LocalDateTime allocationEndAt
) {
    public boolean hasChanges() {
        return title != null || description != null || imageUrl != null || hasScheduleChanges();
    }

    public boolean hasScheduleChanges() {
        return startAt != null || endAt != null || cancelDeadlineAt != null || allocationEndAt != null;
    }
}
