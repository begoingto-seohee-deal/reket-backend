package com.goingon.reketbackend.domain.ai.controller;

import com.goingon.reketbackend.domain.ai.dto.request.AnalyzeSalesRequest;
import com.goingon.reketbackend.domain.ai.dto.response.AnalyzeSalesResponse;
import com.goingon.reketbackend.domain.ai.service.AiAnalysisService;
import com.goingon.reketbackend.global.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이벤트를 가진 판매자만 쓸 수 있는 판매 분석.
 */
@RestController
@RequestMapping("/api/v1/events/{eventId}/ai")
@RequiredArgsConstructor
public class AiAnalysisController {

    private final AiAnalysisService aiAnalysisService;

    @PostMapping("/analysis")
    public ApiResponse<AnalyzeSalesResponse> analyzeSales(
            @AuthenticationPrincipal Long userId,
            @PathVariable Long eventId,
            @Valid @RequestBody AnalyzeSalesRequest request
    ) {
        return ApiResponse.ok(aiAnalysisService.analyze(userId, eventId, request));
    }
}
