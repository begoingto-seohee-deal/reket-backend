package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.domain.store.service.StoreService;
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
    private final LoginPasswordChecker loginPasswordChecker;
    private final JwtProvider jwtProvider;
    private final RefreshTokenStore refreshTokenStore;
    private final AccessTokenBlacklist accessTokenBlacklist;
    private final StoreService storeService;
    private final WaitlistService waitlistService;
    private final AllocationService allocationService;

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
     *
     * <p>트랜잭션을 걸지 않는다. 사용자 조회 한 번이 끝나면 DB 커넥션을 바로 돌려주고, CPU를 많이 쓰는 BCrypt 비교와
     * Refresh 토큰 저장(Redis)은 커넥션 없이 한다. 트랜잭션 안에서 하면 로그인이 몰릴 때 커넥션 풀이 고갈돼 503이 난다. (#117)
     * 대신 BCrypt 비교는 {@link LoginPasswordChecker}로 동시 실행 수를 제한해 CPU를 다른 기능에 남긴다.
     */
    @Override
    public TokenResponse login(LoginRequest request) {
        User user = userMapper.findByEmail(request.email())
                .orElseThrow(() -> new BusinessException(UserErrorCode.INVALID_CREDENTIALS));

        if (!loginPasswordChecker.matches(request.password(), user.getPassword())) {
            throw new BusinessException(UserErrorCode.INVALID_CREDENTIALS);
        }

        return issueTokens(user.getUserId());
    }

    /**
     * Refresh 토큰으로 Access·Refresh를 다시 발급한다.
     * 사용한 Refresh 토큰은 꺼내는 순간 삭제된다(rotation). 없거나 만료·이미 쓴 토큰이면 401.
     *
     * <p>로그인과 같은 이유로 트랜잭션을 걸지 않는다. DB는 사용자 존재 확인 한 번뿐이고, 나머지는 Redis 작업이다. (#117)
     */
    @Override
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

    /**
     * 사용자 행을 잠그고 비밀번호·진행 중인 것을 확인한 뒤 소프트 삭제한다.
     * <ul>
     *     <li>상점: 남아 있으면 판매자 화면·이벤트가 주인 없이 남는다 → 상점부터 삭제</li>
     *     <li>미확정 배정: 재고를 잡고 있다 → 확정 또는 거절부터 (대기보다 먼저 확인)</li>
     *     <li>진행 중 대기: 탈퇴한 사용자에게 재고가 배정되면 3시간 동안 묶여 다른 대기자가 손해 → 대기부터 취소</li>
     *     <li>주문은 막지 않는다. 임시 확보 주문은 10분 뒤 자동 만료되고, 확정 주문은 구매 기록으로 남는다.</li>
     * </ul>
     * Redis 작업(이 기기 Refresh 삭제 → 사용자 전체 Access 토큰 차단)을 트랜잭션 안 마지막에 한다.
     * Redis가 실패하면 탈퇴 전체가 롤백되어 "탈퇴했는데 다른 기기 토큰이 살아 있는" 상태가 생기지 않는다.
     * 차단을 맨 마지막에 둬서, 차단이 남았는데 탈퇴는 롤백된 상태도 생기지 않는다.
     */
    @Override
    @Transactional
    public void withdraw(Long userId, WithdrawRequest request) {
        User user = userMapper.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        if (!passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new BusinessException(UserErrorCode.PASSWORD_MISMATCH);
        }
        if (storeService.hasStores(userId)) {
            throw new BusinessException(UserErrorCode.WITHDRAWAL_STORE_EXISTS);
        }
        // 배정을 대기보다 먼저 본다. 전량 배정된 대기는 확정 전까지 ACTIVE(미배정 0)라, 대기를 먼저 보면
        // "대기를 취소하라"고 안내하지만 그 대기는 취소할 수 없다(NO_REMAINING_QUANTITY). (PR #79 리뷰)
        if (allocationService.hasReservedAllocation(userId)) {
            throw new BusinessException(UserErrorCode.WITHDRAWAL_RESERVED_ALLOCATION);
        }
        if (waitlistService.hasActiveWaitlist(userId)) {
            throw new BusinessException(UserErrorCode.WITHDRAWAL_ACTIVE_WAITLIST);
        }

        if (userMapper.softDelete(userId) != 1) {
            throw new IllegalStateException("잠금 아래에서 탈퇴 처리가 0건입니다. userId=" + userId);
        }
        // Refresh 삭제를 먼저 한다. 사용자 차단을 먼저 하고 Refresh 삭제가 실패하면, 탈퇴는 롤백되는데
        // 차단은 Redis에 남아 다시 로그인해도 30분 동안 막힌다. (PR #79 리뷰)
        if (request.refreshToken() != null) {
            refreshTokenStore.revoke(request.refreshToken());
        }
        accessTokenBlacklist.addUser(userId);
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
