package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.exception.UserErrorCode;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public UserResponse signUp(SignUpRequest request) {
        if (userMapper.findByEmail(request.email()).isPresent()) {
            throw new BusinessException(UserErrorCode.DUPLICATE_EMAIL);
        }

        User user = User.create(
                request.email(),
                passwordEncoder.encode(request.password()),
                request.name(),
                request.phoneNumber()
        );

        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 동시 가입 또는 탈퇴 회원 이메일: 조회는 통과했지만 uk_users_email 제약에 걸린 경우
            throw new BusinessException(UserErrorCode.DUPLICATE_EMAIL);
        }

        return UserResponse.from(user);
    }
}
