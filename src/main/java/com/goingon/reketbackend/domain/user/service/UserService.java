package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
import com.goingon.reketbackend.domain.user.dto.request.WithdrawRequest;
import com.goingon.reketbackend.domain.user.dto.response.TokenResponse;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;

public interface UserService {

    UserResponse signUp(SignUpRequest request);

    TokenResponse login(LoginRequest request);

    TokenResponse reissue(String refreshToken);

    /**
     * @param accessToken 로그아웃 요청의 Access 토큰. 없거나 유효하지 않으면 null (Refresh만 삭제)
     */
    void logout(String refreshToken, String accessToken);

    UserResponse getMyInfo(Long userId);

    UserResponse updateMyInfo(Long userId, UpdateUserRequest request);

    /**
     * 회원 탈퇴 (소프트 삭제). 비밀번호를 다시 확인하고, 진행 중인 상점·대기·배정이 있으면 409로 거절한다.
     * 탈퇴하면 모든 기기의 Access 토큰이 바로 401이 되고, 로그인·재발급이 안 된다.
     */
    void withdraw(Long userId, WithdrawRequest request);
}
