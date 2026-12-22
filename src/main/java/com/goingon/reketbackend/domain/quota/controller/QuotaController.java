package com.goingon.reketbackend.domain.quota.controller;

import com.goingon.reketbackend.domain.quota.dto.response.ProductQuotaResponse;
import com.goingon.reketbackend.domain.quota.service.QuotaService;
import com.goingon.reketbackend.global.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.goingon.reketbackend.global.response.ApiResponse.ok;

@RestController
@RequestMapping("/api/v1/events/{eventId}/quotas")
@RequiredArgsConstructor
public class QuotaController {
    private final QuotaService quotaService;

    // 구매 화면에서 상품마다 호출하지 않도록 이벤트의 모든 상품 한도를 한 번에 반환한다.
    @GetMapping("/me")
    public ApiResponse<List<ProductQuotaResponse>> getMyQuotas(
        @AuthenticationPrincipal Long userId,
        @PathVariable("eventId") Long eventId
    ) {
        return ok(quotaService.getMyQuotas(eventId, userId));
    }
}
