package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.exception.UserErrorCode;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    private static final SignUpRequest REQUEST =
            new SignUpRequest("user@reket.com", "password1!", "홍길동", "010-1234-5678");

    @Mock
    private UserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private UserServiceImpl userService;

    @Test
    @DisplayName("회원가입 시 비밀번호를 해싱해 저장하고 사용자 정보를 반환한다")
    void signUp() {
        given(userMapper.findByEmail(REQUEST.email())).willReturn(Optional.empty());
        given(passwordEncoder.encode(REQUEST.password())).willReturn("hashed");

        UserResponse response = userService.signUp(REQUEST);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getPassword()).isEqualTo("hashed");
        assertThat(saved.getEmail()).isEqualTo(REQUEST.email());
        assertThat(saved.getName()).isEqualTo(REQUEST.name());
        assertThat(saved.getPhoneNumber()).isEqualTo(REQUEST.phoneNumber());

        assertThat(response.email()).isEqualTo(REQUEST.email());
        assertThat(response.name()).isEqualTo(REQUEST.name());
        assertThat(response.phoneNumber()).isEqualTo(REQUEST.phoneNumber());
    }

    @Test
    @DisplayName("이미 가입된 이메일이면 DUPLICATE_EMAIL 예외가 발생하고 저장하지 않는다")
    void signUpDuplicateEmail() {
        given(userMapper.findByEmail(REQUEST.email())).willReturn(Optional.of(mock(User.class)));

        assertThatThrownBy(() -> userService.signUp(REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.DUPLICATE_EMAIL);

        verify(userMapper, never()).insert(any());
        verify(passwordEncoder, never()).encode(any());
    }

    @Test
    @DisplayName("조회 후 저장 사이에 같은 이메일이 먼저 저장되면 DUPLICATE_EMAIL 예외로 바꾼다")
    void signUpDuplicateKeyOnInsert() {
        given(userMapper.findByEmail(REQUEST.email())).willReturn(Optional.empty());
        given(passwordEncoder.encode(REQUEST.password())).willReturn("hashed");
        given(userMapper.insert(any())).willThrow(new DuplicateKeyException("uk_users_email"));

        assertThatThrownBy(() -> userService.signUp(REQUEST))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.DUPLICATE_EMAIL);
    }
}
