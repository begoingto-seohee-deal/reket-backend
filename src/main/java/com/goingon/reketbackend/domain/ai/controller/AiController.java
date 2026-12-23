package com.goingon.reketbackend.domain.ai.controller;

import com.goingon.reketbackend.domain.ai.dto.request.GenerateDescriptionRequest;
import com.goingon.reketbackend.domain.ai.dto.response.GenerateDescriptionResponse;
import com.goingon.reketbackend.domain.ai.service.AiDescriptionService;
import com.goingon.reketbackend.global.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 판매자용 AI 기능. 모두 로그인과 상점 소유권이 필요하다.
 */
@RestController
@RequestMapping("/api/v1/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiDescriptionService aiDescriptionService;

    /**
     * 이벤트 소개글 초안 생성. 만들어진 자원이 없으므로 201이 아니라 200이다.
     */
    @PostMapping("/event-descriptions")
    public ApiResponse<GenerateDescriptionResponse> generateEventDescription(
            @AuthenticationPrincipal Long userId,
            @Valid @RequestBody GenerateDescriptionRequest request
    ) {
        return ApiResponse.ok(aiDescriptionService.generate(userId, request));
    }
}
