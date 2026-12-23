package com.goingon.reketbackend.domain.ai.service;

import com.goingon.reketbackend.domain.ai.dto.request.GenerateDescriptionRequest;
import com.goingon.reketbackend.domain.ai.dto.response.GenerateDescriptionResponse;

public interface AiDescriptionService {

    /**
     * 이벤트 소개글 초안을 만든다. DB에는 아무것도 저장하지 않는다.
     */
    GenerateDescriptionResponse generate(Long userId, GenerateDescriptionRequest request);
}
