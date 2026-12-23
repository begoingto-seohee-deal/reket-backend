package com.goingon.reketbackend.domain.admission.controller;

import com.goingon.reketbackend.domain.admission.dto.response.AdmissionResponse;
import com.goingon.reketbackend.domain.admission.service.AdmissionService;
import com.goingon.reketbackend.global.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 판매 이벤트 접속 대기열 (5.7, QUEUE). 모두 로그인 필요. 사용자 기준이라 여러 탭·기기에서 불러도 자리는 하나다.
 * 대기 화면은 몇 초마다 내 순번을 조회한다. 이 조회가 "아직 대기 중"이라는 신호가 된다.
 */
@RestController
@RequiredArgsConstructor
public class AdmissionController {

    private final AdmissionService admissionService;

    /**
     * 줄 서기. 몇 번을 보내도 결과가 같아서(처음 순번 유지) 항상 200이고 Idempotency-Key를 받지 않는다.
     */
    @PostMapping("/api/v1/events/{eventId}/queue")
    public ResponseEntity<ApiResponse<AdmissionResponse>> enter(@AuthenticationPrincipal Long userId,
                                                                @PathVariable Long eventId) {
        return ResponseEntity.ok(ApiResponse.ok(admissionService.enter(eventId, userId)));
    }

    @GetMapping("/api/v1/events/{eventId}/queue/me")
    public ResponseEntity<ApiResponse<AdmissionResponse>> getMyStatus(@AuthenticationPrincipal Long userId,
                                                                      @PathVariable Long eventId) {
        return ResponseEntity.ok(ApiResponse.ok(admissionService.getMyStatus(eventId, userId)));
    }

    /**
     * 줄에서 나가기 / 입장 반납. 줄에 없어도 200 (다른 삭제 API와 같은 응답 형식).
     */
    @DeleteMapping("/api/v1/events/{eventId}/queue/me")
    public ResponseEntity<ApiResponse<Void>> leave(@AuthenticationPrincipal Long userId,
                                                   @PathVariable Long eventId) {
        admissionService.leave(eventId, userId);
        return ResponseEntity.ok(ApiResponse.ok());
    }
}
