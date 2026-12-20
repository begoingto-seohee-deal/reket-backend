package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
import com.goingon.reketbackend.domain.user.dto.response.TokenResponse;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.exception.UserErrorCode;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.exception.CommonErrorCode;
import com.goingon.reketbackend.global.security.jwt.AccessTokenBlacklist;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.goingon.reketbackend.global.security.jwt.RefreshTokenStore;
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
    private final JwtProvider jwtProvider;
    private final RefreshTokenStore refreshTokenStore;
    private final AccessTokenBlacklist accessTokenBlacklist;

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

    /**
     * 이메일이 없을 때와 비밀번호가 틀릴 때 같은 에러를 반환해 가입 여부를 노출하지 않는다.
     */
    @Override
    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request) {
        User user = userMapper.findByEmail(request.email())
                .orElseThrow(() -> new BusinessException(UserErrorCode.INVALID_CREDENTIALS));

        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new BusinessException(UserErrorCode.INVALID_CREDENTIALS);
        }

        return issueTokens(user.getUserId());
    }

    /**
     * Refresh 토큰으로 Access·Refresh를 다시 발급한다.
     * 사용한 Refresh 토큰은 꺼내는 순간 삭제된다(rotation). 없거나 만료·이미 쓴 토큰이면 401.
     */
    @Override
    @Transactional(readOnly = true)
    public TokenResponse reissue(String refreshToken) {
        Long userId = refreshTokenStore.consume(refreshToken)
                .orElseThrow(() -> new BusinessException(UserErrorCode.INVALID_REFRESH_TOKEN));

        // 탈퇴·없는 사용자에게는 재발급하지 않는다. (사용한 토큰은 이미 삭제됨)
        if (userMapper.findById(userId).isEmpty()) {
            throw new BusinessException(UserErrorCode.INVALID_REFRESH_TOKEN);
        }
        return issueTokens(userId);
    }

    /**
     * 이 기기만 로그아웃한다.
     * Refresh 토큰을 삭제하고, 요청의 Access 토큰은 남은 유효 시간 동안 블랙리스트에 올려 즉시 사용할 수 없게 한다.
     * Access 토큰이 없거나 이미 만료·위조된 경우에는 Refresh만 삭제한다.
     */
    @Override
    public void logout(String refreshToken, String accessToken) {
        refreshTokenStore.revoke(refreshToken);

        if (accessToken != null) {
            jwtProvider.parse(accessToken).ifPresent(accessTokenBlacklist::add);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public UserResponse getMyInfo(Long userId) {
        return UserResponse.from(findCurrentUser(userId));
    }

    @Override
    @Transactional
    public UserResponse updateMyInfo(Long userId, UpdateUserRequest request) {
        User user = findCurrentUser(userId);
        user.updateProfile(request.name(), request.phoneNumber());

        if (userMapper.updateProfile(user) == 0) {
            // 조회 후 수정 사이에 탈퇴 처리된 경우
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }

        return UserResponse.from(user);
    }

    private TokenResponse issueTokens(Long userId) {
        return TokenResponse.bearer(
                jwtProvider.createAccessToken(userId),
                jwtProvider.getAccessTokenExpirationSeconds(),
                refreshTokenStore.issue(userId),
                refreshTokenStore.getExpirationSeconds()
        );
    }

    /**
     * 토큰의 사용자를 조회한다. JWT 필터는 DB를 조회하지 않으므로 탈퇴했거나 없는 사용자의 토큰도 여기까지 온다.
     * 이 경우 자원이 없는 것이 아니라 인증 정보가 유효하지 않은 것이므로 401로 응답해 재로그인을 유도한다.
     */
    private User findCurrentUser(Long userId) {
        return userMapper.findById(userId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
    }
}
