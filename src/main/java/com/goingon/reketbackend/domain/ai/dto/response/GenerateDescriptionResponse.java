package com.goingon.reketbackend.domain.ai.dto.response;

/**
 * AI가 만든 초안. 저장하지 않으며, 판매자가 이벤트를 저장해야 반영된다.
 */
public record GenerateDescriptionResponse(String description) {
}
