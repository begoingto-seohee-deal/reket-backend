package com.goingon.reketbackend.domain.user.controller;

import com.goingon.reketbackend.domain.user.dto.request.UpdateUserRequest;
import com.goingon.reketbackend.domain.user.dto.request.WithdrawRequest;
import com.goingon.reketbackend.domain.user.dto.response.UserResponse;
import com.goingon.reketbackend.domain.user.service.UserService;
import com.goingon.reketbackend.global.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserResponse>> getMyInfo(@AuthenticationPrincipal Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(userService.getMyInfo(userId)));
    }

    @PatchMapping("/me")
    public ResponseEntity<ApiResponse<UserResponse>> updateMyInfo(@AuthenticationPrincipal Long userId,
                                                                  @Valid @RequestBody UpdateUserRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(userService.updateMyInfo(userId, request)));
    }

    /**
     * 회원 탈퇴. 성공하면 프론트는 저장한 토큰을 지우고 로그아웃 상태로 바꾼다.
     */
    @DeleteMapping("/me")
    public ResponseEntity<ApiResponse<Void>> withdraw(@AuthenticationPrincipal Long userId,
                                                      @Valid @RequestBody WithdrawRequest request) {
        userService.withdraw(userId, request);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
