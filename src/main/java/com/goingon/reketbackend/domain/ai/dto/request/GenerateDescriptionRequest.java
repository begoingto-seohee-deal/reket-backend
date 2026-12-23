package com.goingon.reketbackend.domain.ai.dto.request;

import com.goingon.reketbackend.domain.ai.entity.DescriptionTone;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 이벤트를 만들기 전에도 쓸 수 있어야 하므로 이벤트 ID를 받지 않는다.
 */
public record GenerateDescriptionRequest(

        @NotNull(message = "상점 ID는 필수입니다.")
        @Positive(message = "상점 ID는 양수여야 합니다.")
        Long storeId,

        @NotBlank(message = "이벤트 제목은 필수입니다.")
        @Size(max = 150, message = "제목은 150자 이하여야 합니다.")
        String title,

        // 선택 입력
        @Size(max = 200, message = "키워드는 200자 이하여야 합니다.")
        String keywords,

        @NotNull(message = "말투는 필수입니다.")
        DescriptionTone tone
) {
}
