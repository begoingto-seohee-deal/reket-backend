package com.goingon.reketbackend.domain.waitlist.controller;

import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistApplyRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistQuantityUpdateRequest;
import com.goingon.reketbackend.domain.waitlist.dto.request.WaitlistSearchRequest;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistApplyResult;
import com.goingon.reketbackend.domain.waitlist.dto.response.WaitlistResponse;
import com.goingon.reketbackend.domain.waitlist.exception.WaitlistErrorCode;
import com.goingon.reketbackend.domain.waitlist.service.WaitlistService;
import com.goingon.reketbackend.global.exception.BusinessException;
import com.goingon.reketbackend.global.response.ApiResponse;
import com.goingon.reketbackend.global.response.PageResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class WaitlistController {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 100; // waitlists.idempotency_key VARCHAR(100)

    private final WaitlistService waitlistService;

    /**
     * 새 신청이면 201, 같은 Idempotency-Key의 재요청이면 처음 결과를 200으로 돌려준다.
     */
    @PostMapping("/api/v1/waitlists")
    public ResponseEntity<ApiResponse<WaitlistResponse>> apply(
            @AuthenticationPrincipal Long userId,
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false) String idempotencyKey,
            @Valid @RequestBody WaitlistApplyRequest request) {
        validateIdempotencyKey(idempotencyKey);

        WaitlistApplyResult result = waitlistService.apply(userId, request, idempotencyKey);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(result.waitlist()));
    }

    @GetMapping("/api/v1/users/me/waitlists")
    public ResponseEntity<ApiResponse<PageResponse<WaitlistResponse>>> getMyWaitlists(
            @AuthenticationPrincipal Long userId,
            @Valid @ModelAttribute WaitlistSearchRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(waitlistService.getMyWaitlists(userId, request)));
    }

    @GetMapping("/api/v1/waitlists/{waitlistId}")
    public ResponseEntity<ApiResponse<WaitlistResponse>> getWaitlist(@AuthenticationPrincipal Long userId,
                                                                     @PathVariable Long waitlistId) {
        return ResponseEntity.ok(ApiResponse.ok(waitlistService.getWaitlist(userId, waitlistId)));
    }

    @PatchMapping("/api/v1/waitlists/{waitlistId}")
    public ResponseEntity<ApiResponse<WaitlistResponse>> decreaseQuantity(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long waitlistId,
            @Valid @RequestBody WaitlistQuantityUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(
                waitlistService.decreaseQuantity(userId, waitlistId, request.quantity())));
    }

    @DeleteMapping("/api/v1/waitlists/{waitlistId}")
    public ResponseEntity<ApiResponse<Void>> cancel(@AuthenticationPrincipal Long userId,
                                                    @PathVariable Long waitlistId) {
        waitlistService.cancel(userId, waitlistId);
        return ResponseEntity.ok(ApiResponse.ok());
    }

    private static void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()
                || idempotencyKey.length() > IDEMPOTENCY_KEY_MAX_LENGTH) {
            throw new BusinessException(WaitlistErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
    }
}
