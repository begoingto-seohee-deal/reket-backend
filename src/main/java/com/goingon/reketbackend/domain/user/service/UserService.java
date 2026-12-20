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

    void logout(String refreshToken);

    UserResponse getMyInfo(Long userId);

    UserResponse updateMyInfo(Long userId, UpdateUserRequest request);
}
