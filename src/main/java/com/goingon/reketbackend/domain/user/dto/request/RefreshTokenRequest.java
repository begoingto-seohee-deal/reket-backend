package com.goingon.reketbackend.domain.user.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * 재발급·로그아웃 요청. 추후 HttpOnly 쿠키로 바꾸면 컨트롤러에서 쿠키 값을 이 DTO 대신 넘긴다.
 */
public record RefreshTokenRequest(

        @NotBlank(message = "Refresh 토큰은 필수입니다.")
        String refreshToken
) {
}
