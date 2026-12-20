package com.goingon.reketbackend.domain.waitlist.dto.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 미배정 수량 감소. 변경 후의 미배정 수량을 보낸다. 0으로 만들려면 취소 API를 쓴다.
 */
public record WaitlistQuantityUpdateRequest(

        @NotNull(message = "변경할 수량은 필수입니다.")
        @Min(value = 1, message = "변경할 수량은 1 이상이어야 합니다. 전체 취소는 취소 API를 사용해 주세요.")
        Integer quantity
) {
}
