package com.goingon.reketbackend.domain.ai.service;

import com.goingon.reketbackend.domain.ai.dto.request.AnalyzeSalesRequest;
import com.goingon.reketbackend.domain.ai.dto.response.AnalyzeSalesResponse;

public interface AiAnalysisService {

    /**
     * 이벤트의 판매 집계를 근거로 판매자의 질문에 답한다. DB에는 아무것도 저장하지 않는다.
     */
    AnalyzeSalesResponse analyze(Long userId, Long eventId, AnalyzeSalesRequest request);
}
