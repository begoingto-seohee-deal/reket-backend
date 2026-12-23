package com.goingon.reketbackend.domain.notification.controller;

import com.goingon.reketbackend.domain.notification.dto.request.NotificationSearchRequest;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationReadAllResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationResponse;
import com.goingon.reketbackend.domain.notification.dto.response.NotificationUnreadCountResponse;
import com.goingon.reketbackend.domain.notification.service.NotificationService;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 알림 목록·읽음 처리 (NOTI-002). 모두 로그인 필요.
 * 단건·전체 읽음 모두 몇 번을 보내도 결과가 같아서(처음 읽은 시각 유지) Idempotency-Key를 받지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @GetMapping("/api/v1/users/me/notifications")
    public ResponseEntity<ApiResponse<PageResponse<NotificationResponse>>> getMyNotifications(
            @AuthenticationPrincipal Long userId,
            @Valid @ModelAttribute NotificationSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(notificationService.getMyNotifications(userId, request)));
    }

    /**
     * 안 읽은 알림 수 (헤더 배지). 로그인·새로고침 때 한 번 부르고, 이후에는 읽음 응답과 실시간 알림으로 화면에서 맞춘다.
     */
    @GetMapping("/api/v1/users/me/notifications/unread-count")
    public ResponseEntity<ApiResponse<NotificationUnreadCountResponse>> getUnreadCount(
            @AuthenticationPrincipal Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(notificationService.getUnreadCount(userId)));
    }

    @PatchMapping("/api/v1/notifications/{notificationId}/read")
    public ResponseEntity<ApiResponse<NotificationResponse>> read(@AuthenticationPrincipal Long userId,
                                                                  @PathVariable Long notificationId) {
        return ResponseEntity.ok(ApiResponse.ok(notificationService.read(userId, notificationId)));
    }

    @PatchMapping("/api/v1/users/me/notifications/read-all")
    public ResponseEntity<ApiResponse<NotificationReadAllResponse>> readAll(@AuthenticationPrincipal Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(notificationService.readAll(userId)));
    }
}
