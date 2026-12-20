package com.goingon.reketbackend.domain.store.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 상점 등록·수정 공통 요청. 수정은 전체 값을 보내고, 선택 항목을 비우면 null로 저장된다.
 */
public record StoreRequest(

        @NotNull(message = "카테고리는 필수입니다.")
        @Positive(message = "카테고리 ID가 올바르지 않습니다.")
        Integer categoryId,

        @NotBlank(message = "상점 이름은 필수입니다.")
        @Size(max = 100, message = "상점 이름은 100자 이하여야 합니다.")
        String name,

        @Size(max = 2000, message = "상점 설명은 2000자 이하여야 합니다.")
        String description,

        @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
        @Pattern(regexp = "^https?://\\S+$", message = "이미지 URL 형식이 올바르지 않습니다.")
        String imageUrl,

        @NotBlank(message = "상점 전화번호는 필수입니다.")
        @Pattern(
                regexp = "^0\\d{1,2}-\\d{3,4}-\\d{4}$",
                message = "전화번호 형식이 올바르지 않습니다. (예: 02-123-4567, 010-1234-5678)"
        )
        String phoneNumber,

        @Email(message = "이메일 형식이 올바르지 않습니다.")
        @Size(max = 255, message = "이메일은 255자 이하여야 합니다.")
        String email,

        @NotBlank(message = "사업자등록번호는 필수입니다.")
        @Pattern(
                regexp = "^\\d{3}-\\d{2}-\\d{5}$",
                message = "사업자등록번호 형식이 올바르지 않습니다. (예: 123-45-67890)"
        )
        String businessRegistrationNumber
) {
}
