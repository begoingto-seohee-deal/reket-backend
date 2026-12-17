package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
import com.goingon.reketbackend.domain.user.dto.response.LoginResponse;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;

public interface UserService {

    UserResponse signUp(SignUpRequest request);

    LoginResponse login(LoginRequest request);

    UserResponse getMyInfo(Long userId);

    UserResponse updateMyInfo(Long userId, UpdateUserRequest request);
}
