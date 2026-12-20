package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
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
}
