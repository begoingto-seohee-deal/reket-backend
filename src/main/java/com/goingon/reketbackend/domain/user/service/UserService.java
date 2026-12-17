package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;

public interface UserService {

    UserResponse signUp(SignUpRequest request);
}
