package com.goingon.reketbackend.domain.waitlist.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 대기 신청. 기존 신청에 수량을 더하고 싶으면 새 신청으로 등록한다. (POL-WAIT-007, 마지막 순번)
 */
public record WaitlistApplyRequest(

        @NotNull(message = "상품 ID는 필수입니다.")
        @Positive(message = "상품 ID가 올바르지 않습니다.")
        Long productId,

        @NotNull(message = "신청 수량은 필수입니다.")
        @Min(value = 1, message = "신청 수량은 1 이상이어야 합니다.")
        Integer quantity
) {
}
