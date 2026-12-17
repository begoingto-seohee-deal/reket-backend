package com.goingon.reketbackend.domain.user.dto.response;

import com.goingon.reketbackend.domain.user.entity.User;

public record UserResponse(
        Long userId,
        String email,
        String name,
        String phoneNumber
) {

    public static UserResponse from(User user) {
        return new UserResponse(
                user.getUserId(),
                user.getEmail(),
                user.getName(),
                user.getPhoneNumber()
        );
    }
}
