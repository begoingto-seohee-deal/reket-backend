package com.goingon.reketbackend.domain.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AnalyzeSalesRequest(

        @NotBlank(message = "질문은 필수입니다.")
        @Size(max = 200, message = "질문은 200자 이하여야 합니다.")
        String question
) {
}
