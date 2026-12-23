package com.goingon.reketbackend.domain.user.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * 회원 탈퇴. 비밀번호를 다시 확인한다.
 *
 * @param refreshToken 이 기기의 Refresh 토큰 (선택). 보내면 바로 삭제한다.
 *                     다른 기기의 Refresh 토큰은 재발급 시 탈퇴 사용자라 거절된다.
 */
public record WithdrawRequest(

        @NotBlank(message = "비밀번호는 필수입니다.")
        String password,

        String refreshToken
) {
}
