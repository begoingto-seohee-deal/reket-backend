package com.goingon.reketbackend.domain.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * AI 호출 설정 (application.yml의 reket.ai).
 *
 * @param apiKey          OpenAI 호환 API 키(환경변수 OPENAI_API_KEY). 비어 있으면 AI 기능만 503이고 나머지 기능은 그대로 동작한다
 * @param baseUrl         Responses API 주소의 앞부분. SSAFY GMS를 거치므로 환경변수로 바꿀 수 있게 둔다
 * @param model           사용할 모델 이름
 * @param connectTimeout  연결 최대 시간
 * @param readTimeout     응답을 기다리는 최대 시간. 프론트의 AI 요청 제한 시간(40초)보다 짧아야 서버의 오류 안내가 먼저 도착한다
 * @param maxOutputTokens 한 번에 만들 수 있는 최대 토큰. 비용이 예상보다 커지지 않게 막는다
 * @param dailyLimit      사용자 한 명이 하루에 호출할 수 있는 횟수
 */
@ConfigurationProperties(prefix = "reket.ai")
public record AiProperties(
        String apiKey,
        String baseUrl,
        String model,
        Duration connectTimeout,
        Duration readTimeout,
        int maxOutputTokens,
        int dailyLimit
) {

    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    // 기본 toString은 키를 그대로 드러내므로 로그에 남지 않게 뺀다.
    @Override
    public String toString() {
        return "AiProperties[baseUrl=" + baseUrl + ", model=" + model + ", configured=" + isConfigured() + "]";
    }
}
