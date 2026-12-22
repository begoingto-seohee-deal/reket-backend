package com.goingon.reketbackend.domain.allocation.controller;

import com.goingon.reketbackend.domain.allocation.dto.request.AllocationSearchRequest;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationConfirmResponse;
import com.goingon.reketbackend.domain.allocation.dto.response.AllocationResponse;
import com.goingon.reketbackend.domain.allocation.service.AllocationService;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 취소 재고 배정 조회·구매 확정·거절. 모두 로그인 필요.
 * 확정·거절은 상태 기반으로 한 번만 성공한다(재요청은 409 ALLOCATION_NOT_RESERVED). 그래서 Idempotency-Key를 받지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class AllocationController {

    private final AllocationService allocationService;

    @GetMapping("/api/v1/users/me/allocations")
    public ResponseEntity<ApiResponse<PageResponse<AllocationResponse>>> getMyAllocations(
            @AuthenticationPrincipal Long userId,
            @Valid @ModelAttribute AllocationSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(allocationService.getMyAllocations(userId, request)));
    }

    @GetMapping("/api/v1/allocations/{allocationId}")
    public ResponseEntity<ApiResponse<AllocationResponse>> getAllocation(@AuthenticationPrincipal Long userId,
                                                                         @PathVariable Long allocationId) {
        return ResponseEntity.ok(ApiResponse.ok(allocationService.getAllocation(userId, allocationId)));
    }

    @PostMapping("/api/v1/allocations/{allocationId}/confirm")
    public ResponseEntity<ApiResponse<AllocationConfirmResponse>> confirm(@AuthenticationPrincipal Long userId,
                                                                         @PathVariable Long allocationId) {
        return ResponseEntity.ok(ApiResponse.ok(allocationService.confirm(userId, allocationId)));
    }

    @PostMapping("/api/v1/allocations/{allocationId}/reject")
    public ResponseEntity<ApiResponse<AllocationResponse>> reject(@AuthenticationPrincipal Long userId,
                                                                  @PathVariable Long allocationId) {
        return ResponseEntity.ok(ApiResponse.ok(allocationService.reject(userId, allocationId)));
    }
}
