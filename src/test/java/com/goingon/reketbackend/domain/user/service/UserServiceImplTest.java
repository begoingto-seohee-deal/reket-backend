package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.store.service.StoreService;
import com.goingon.reketbackend.domain.user.config.LoginProperties;
import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
import com.goingon.reketbackend.domain.user.dto.request.WithdrawRequest;
import com.goingon.reketbackend.domain.user.dto.response.TokenResponse;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.exception.UserErrorCode;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.CommonErrorCode;
import com.goingon.reketbackend.global.security.jwt.AccessTokenBlacklist;
import com.goingon.reketbackend.global.security.jwt.AccessTokenClaims;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.goingon.reketbackend.global.security.jwt.RefreshTokenStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    private static final SignUpRequest REQUEST =
            new SignUpRequest("user@reket.com", "password1!", "홍길동", "010-1234-5678");

    @Mock
    private UserMapper userMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtProvider jwtProvider;

    @Mock
    private RefreshTokenStore refreshTokenStore;

    @Mock
    private AccessTokenBlacklist accessTokenBlacklist;

    @Mock
    private StoreService storeService;

    @Mock
    private WaitlistService waitlistService;

    @Mock
    private AllocationService allocationService;

    private UserServiceImpl userService;

    // 로그인 비밀번호 비교기는 실제 객체로 둔다. 비교 결과는 위의 passwordEncoder mock이 정한다. (#117)
    @BeforeEach
    void setUp() {
        LoginPasswordChecker loginPasswordChecker =
                new LoginPasswordChecker(passwordEncoder, new LoginProperties(4, Duration.ofSeconds(2)));
        userService = new UserServiceImpl(userMapper, passwordEncoder, loginPasswordChecker, jwtProvider,
                refreshTokenStore, accessTokenBlacklist, storeService, waitlistService, allocationService);
    }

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

    @Test
    @DisplayName("이메일과 비밀번호가 맞으면 Access·Refresh 토큰을 발급한다")
    void login() {
        User user = mock(User.class);
        when(user.getUserId()).thenReturn(7L);
        when(user.getPassword()).thenReturn("hashed");
        given(userMapper.findByEmail("user@reket.com")).willReturn(Optional.of(user));
        given(passwordEncoder.matches("password1!", "hashed")).willReturn(true);
        given(jwtProvider.createAccessToken(7L)).willReturn("access-token");
        given(jwtProvider.getAccessTokenExpirationSeconds()).willReturn(1800L);
        given(refreshTokenStore.issue(7L)).willReturn("refresh-token");
        given(refreshTokenStore.getExpirationSeconds()).willReturn(604800L);

        TokenResponse response = userService.login(new LoginRequest("user@reket.com", "password1!"));

        assertThat(response.accessToken()).isEqualTo("access-token");
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(1800L);
        assertThat(response.refreshToken()).isEqualTo("refresh-token");
        assertThat(response.refreshExpiresIn()).isEqualTo(604800L);
    }

    @Test
    @DisplayName("가입되지 않은 이메일이면 INVALID_CREDENTIALS 예외가 발생한다")
    void loginUnknownEmail() {
        given(userMapper.findByEmail("nobody@reket.com")).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.login(new LoginRequest("nobody@reket.com", "password1!")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.INVALID_CREDENTIALS);

        verify(jwtProvider, never()).createAccessToken(any());
    }

    @Test
    @DisplayName("비밀번호가 틀리면 INVALID_CREDENTIALS 예외가 발생하고 토큰을 발급하지 않는다")
    void loginWrongPassword() {
        User user = mock(User.class);
        when(user.getPassword()).thenReturn("hashed");
        given(userMapper.findByEmail("user@reket.com")).willReturn(Optional.of(user));
        given(passwordEncoder.matches("wrong1!", "hashed")).willReturn(false);

        assertThatThrownBy(() -> userService.login(new LoginRequest("user@reket.com", "wrong1!")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.INVALID_CREDENTIALS);

        verify(jwtProvider, never()).createAccessToken(any());
    }

    @Test
    @DisplayName("내 정보 조회 시 사용자 정보를 반환한다")
    void getMyInfo() {
        User user = User.create("me@reket.com", "hashed", "홍길동", "010-1234-5678");
        given(userMapper.findById(7L)).willReturn(Optional.of(user));

        UserResponse response = userService.getMyInfo(7L);

        assertThat(response.email()).isEqualTo("me@reket.com");
        assertThat(response.name()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("토큰의 사용자가 없거나 탈퇴했으면 내 정보 조회 시 UNAUTHORIZED 예외가 발생한다")
    void getMyInfoNotFound() {
        given(userMapper.findById(7L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.getMyInfo(7L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(CommonErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("내 정보 수정 시 이름과 전화번호를 바꿔 저장하고 바뀐 정보를 반환한다")
    void updateMyInfo() {
        User user = User.create("me@reket.com", "hashed", "이전", "010-0000-0000");
        given(userMapper.findById(7L)).willReturn(Optional.of(user));
        given(userMapper.updateProfile(user)).willReturn(1);

        UserResponse response = userService.updateMyInfo(7L, new UpdateUserRequest("이후", "010-9999-9999"));

        verify(userMapper).updateProfile(user);
        assertThat(response.name()).isEqualTo("이후");
        assertThat(response.phoneNumber()).isEqualTo("010-9999-9999");
        assertThat(response.email()).isEqualTo("me@reket.com");
    }

    @Test
    @DisplayName("토큰의 사용자가 없으면 내 정보 수정 시 UNAUTHORIZED 예외가 발생하고 저장하지 않는다")
    void updateMyInfoNotFound() {
        given(userMapper.findById(7L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.updateMyInfo(7L, new UpdateUserRequest("이후", "010-9999-9999")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(CommonErrorCode.UNAUTHORIZED);

        verify(userMapper, never()).updateProfile(any());
    }

    @Test
    @DisplayName("조회 후 수정 사이에 탈퇴 처리되어 0건이 수정되면 UNAUTHORIZED 예외가 발생한다")
    void updateMyInfoDeletedConcurrently() {
        User user = User.create("me@reket.com", "hashed", "이전", "010-0000-0000");
        given(userMapper.findById(7L)).willReturn(Optional.of(user));
        given(userMapper.updateProfile(user)).willReturn(0);

        assertThatThrownBy(() -> userService.updateMyInfo(7L, new UpdateUserRequest("이후", "010-9999-9999")))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(CommonErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("유효한 Refresh 토큰이면 사용한 토큰을 꺼내(삭제) 새 Access·Refresh를 발급한다")
    void reissue() {
        given(refreshTokenStore.consume("old-refresh")).willReturn(Optional.of(7L));
        given(userMapper.findById(7L)).willReturn(Optional.of(mock(User.class)));
        given(jwtProvider.createAccessToken(7L)).willReturn("new-access");
        given(refreshTokenStore.issue(7L)).willReturn("new-refresh");

        TokenResponse response = userService.reissue("old-refresh");

        assertThat(response.accessToken()).isEqualTo("new-access");
        assertThat(response.refreshToken()).isEqualTo("new-refresh");
        verify(refreshTokenStore).consume("old-refresh");
    }

    @Test
    @DisplayName("없거나 만료·이미 사용된 Refresh 토큰이면 INVALID_REFRESH_TOKEN이고 새 토큰을 발급하지 않는다")
    void reissueInvalidToken() {
        given(refreshTokenStore.consume("unknown")).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.reissue("unknown"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.INVALID_REFRESH_TOKEN);

        verify(jwtProvider, never()).createAccessToken(any());
        verify(refreshTokenStore, never()).issue(any());
    }

    @Test
    @DisplayName("토큰의 사용자가 없거나 탈퇴했으면 INVALID_REFRESH_TOKEN이고 새 토큰을 발급하지 않는다")
    void reissueUnknownUser() {
        given(refreshTokenStore.consume("old-refresh")).willReturn(Optional.of(7L));
        given(userMapper.findById(7L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.reissue("old-refresh"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(UserErrorCode.INVALID_REFRESH_TOKEN);

        verify(refreshTokenStore, never()).issue(any());
    }

    @Test
    @DisplayName("로그아웃하면 Refresh 토큰을 삭제하고 유효한 Access 토큰은 블랙리스트에 올린다")
    void logoutWithAccessToken() {
        AccessTokenClaims claims = new AccessTokenClaims(7L, "jti-1", java.time.Instant.parse("2026-12-21T10:30:00Z"));
        given(jwtProvider.parse("access-token")).willReturn(Optional.of(claims));

        userService.logout("device-refresh", "access-token");

        verify(refreshTokenStore).revoke("device-refresh");
        verify(accessTokenBlacklist).add(claims);
    }

    @Test
    @DisplayName("Access 토큰 없이 로그아웃하면 Refresh 토큰만 삭제한다")
    void logoutWithoutAccessToken() {
        userService.logout("device-refresh", null);

        verify(refreshTokenStore).revoke("device-refresh");
        verify(accessTokenBlacklist, never()).add(any());
    }

    @Test
    @DisplayName("Access 토큰이 만료·위조돼 검증에 실패하면 블랙리스트에 올리지 않고 Refresh만 삭제한다")
    void logoutWithInvalidAccessToken() {
        given(jwtProvider.parse("broken")).willReturn(Optional.empty());

        userService.logout("device-refresh", "broken");

        verify(refreshTokenStore).revoke("device-refresh");
        verify(accessTokenBlacklist, never()).add(any());
    }

    // ---- 회원 탈퇴 ----

    private static final Long WITHDRAW_USER_ID = 7L;

    private User withdrawUser() {
        User user = User.create("bye@reket.com", "hashed", "탈퇴", "010-1234-5678");
        ReflectionTestUtils.setField(user, "userId", WITHDRAW_USER_ID);
        return user;
    }

    private void givenWithdrawable() {
        given(userMapper.findByIdForUpdate(WITHDRAW_USER_ID)).willReturn(Optional.of(withdrawUser()));
        given(passwordEncoder.matches("password1!", "hashed")).willReturn(true);
    }

    @Test
    @DisplayName("탈퇴: 소프트 삭제 → 이 기기 Refresh 삭제 → 사용자 전체 토큰 차단 순서 (차단이 마지막이라 롤백 시 차단이 남지 않음)")
    void withdraw() {
        givenWithdrawable();
        given(userMapper.softDelete(WITHDRAW_USER_ID)).willReturn(1);

        userService.withdraw(WITHDRAW_USER_ID, new WithdrawRequest("password1!", "refresh-token"));

        InOrder order = inOrder(userMapper, refreshTokenStore, accessTokenBlacklist);
        order.verify(userMapper).softDelete(WITHDRAW_USER_ID);
        order.verify(refreshTokenStore).revoke("refresh-token");
        order.verify(accessTokenBlacklist).addUser(WITHDRAW_USER_ID);
    }

    @Test
    @DisplayName("탈퇴: Refresh 토큰을 안 보내면 Refresh 삭제는 하지 않는다 (다른 기기와 같이 재발급 시 거절됨)")
    void withdrawWithoutRefreshToken() {
        givenWithdrawable();
        given(userMapper.softDelete(WITHDRAW_USER_ID)).willReturn(1);

        userService.withdraw(WITHDRAW_USER_ID, new WithdrawRequest("password1!", null));

        verify(accessTokenBlacklist).addUser(WITHDRAW_USER_ID);
        verify(refreshTokenStore, never()).revoke(any());
    }

    @Test
    @DisplayName("탈퇴: 비밀번호가 틀리면 400 PASSWORD_MISMATCH (401이 아니다. 로그인은 유지)")
    void withdrawWrongPassword() {
        given(userMapper.findByIdForUpdate(WITHDRAW_USER_ID)).willReturn(Optional.of(withdrawUser()));
        given(passwordEncoder.matches("wrong", "hashed")).willReturn(false);

        assertThatThrownBy(() -> userService.withdraw(WITHDRAW_USER_ID, new WithdrawRequest("wrong", null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(UserErrorCode.PASSWORD_MISMATCH);
        verify(userMapper, never()).softDelete(any());
        verify(accessTokenBlacklist, never()).addUser(any());
    }

    @Test
    @DisplayName("탈퇴: 상점 → 미확정 배정 → 진행 중 대기 순서로 확인해 각각 409이고 삭제하지 않는다")
    void withdrawBlocked() {
        givenWithdrawable();
        given(storeService.hasStores(WITHDRAW_USER_ID)).willReturn(true, false, false);
        given(allocationService.hasReservedAllocation(WITHDRAW_USER_ID)).willReturn(true, false);
        given(waitlistService.hasActiveWaitlist(WITHDRAW_USER_ID)).willReturn(true);
        WithdrawRequest request = new WithdrawRequest("password1!", null);

        assertThatThrownBy(() -> userService.withdraw(WITHDRAW_USER_ID, request))
                .extracting("errorCode").isEqualTo(UserErrorCode.WITHDRAWAL_STORE_EXISTS);
        assertThatThrownBy(() -> userService.withdraw(WITHDRAW_USER_ID, request))
                .extracting("errorCode").isEqualTo(UserErrorCode.WITHDRAWAL_RESERVED_ALLOCATION);
        assertThatThrownBy(() -> userService.withdraw(WITHDRAW_USER_ID, request))
                .extracting("errorCode").isEqualTo(UserErrorCode.WITHDRAWAL_ACTIVE_WAITLIST);
        verify(userMapper, never()).softDelete(any());
        verify(accessTokenBlacklist, never()).addUser(any());
    }

    @Test
    @DisplayName("탈퇴: 이미 탈퇴했거나 없는 사용자의 토큰이면 401 UNAUTHORIZED")
    void withdrawUnknownUser() {
        given(userMapper.findByIdForUpdate(WITHDRAW_USER_ID)).willReturn(Optional.empty());

        assertThatThrownBy(() -> userService.withdraw(WITHDRAW_USER_ID, new WithdrawRequest("password1!", null)))
                .extracting("errorCode").isEqualTo(CommonErrorCode.UNAUTHORIZED);
    }
}
