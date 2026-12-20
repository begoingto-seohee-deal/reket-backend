package com.goingon.reketbackend.domain.event.dto.request;

import com.goingon.reketbackend.domain.event.entity.SaleEvent;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public record CreateEventRequest(

    @NotNull(message = "상점 ID는 필수입니다.")
    @Positive(message = "상점 ID는 양수여야 합니다.")
    Long storeId,

    @NotBlank(message = "이벤트 제목은 필수입니다.")
    @Size(max = 150, message = "제목은 150자 이하여야 합니다.")
    String title,

    // 선택 입력
    String description,

    @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
    String imageUrl,

    @NotNull(message = "판매 시작 시간은 필수입니다.")
    LocalDateTime startAt,

    @NotNull(message = "판매 종료 시간은 필수입니다.")
    LocalDateTime endAt,

    @NotNull(message = "주문 취소 기한은 필수입니다.")
    LocalDateTime cancelDeadlineAt,

    @NotNull(message = "재배정 마감 시간은 필수입니다.")
    LocalDateTime allocationEndAt

) {
    public SaleEvent toEntity() {
        return SaleEvent
            .builder()
            .storeId(storeId)
            .title(title)
            .description(description)
            .imageUrl(imageUrl)
            .startAt(startAt)
            .endAt(endAt)
            .cancelDeadlineAt(cancelDeadlineAt)
            .allocationEndAt(allocationEndAt)
            .build();
    }

}
