package com.goingon.reketbackend.domain.ai.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.goingon.reketbackend.domain.ai.config.AiProperties;
import com.goingon.reketbackend.domain.ai.exception.AiErrorCode;
import com.goingon.reketbackend.global.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * OpenAI Responses API 호출 (POST {baseUrl}/responses).
 * 자동으로 다시 보내지 않는다. 호출마다 비용이 들어 다시 시도할지는 사용자가 정한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OpenAiTextClient implements AiTextClient {

    private static final String STATUS_COMPLETED = "completed";
    private static final String CONTENT_OUTPUT_TEXT = "output_text";
    private static final String SPECIAL_TOKEN_PREFIX = "<|";

    private final RestClient aiRestClient;
    private final AiProperties properties;

    @Override
    public String generate(String instructions, String input) {
        Map<String, Object> body = Map.of(
                "model", properties.model(),
                "instructions", instructions,
                "input", input,
                "max_output_tokens", properties.maxOutputTokens(),
                // 짧은 글이라 깊은 추론이 필요 없다. 낮출수록 빠르고 비용이 준다.
                "reasoning", Map.of("effort", "low"),
                "store", false);

        ResponsesResult result;
        try {
            result = aiRestClient.post()
                    .uri("/responses")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(ResponsesResult.class);
        } catch (RestClientResponseException e) {
            // 응답 본문에는 키 일부나 입력이 섞일 수 있어 상태 코드만 남긴다.
            log.error("AI 호출 실패: status={}", e.getStatusCode().value());
            throw new BusinessException(AiErrorCode.AI_GENERATION_FAILED);
        } catch (RestClientException e) {
            log.error("AI 호출 실패: {}", e.getClass().getSimpleName());
            throw new BusinessException(AiErrorCode.AI_GENERATION_FAILED);
        }

        // 토큰 한도에 걸리면 incomplete로 와서 글이 중간에 끊겨 있으므로 쓰지 않는다.
        if (result == null || !STATUS_COMPLETED.equals(result.status())) {
            log.error("AI 응답이 완료되지 않음: status={}", result == null ? null : result.status());
            throw new BusinessException(AiErrorCode.AI_GENERATION_FAILED);
        }
        String text = result.outputText();
        if (text.isBlank()) {
            log.error("AI 응답에 글이 없음");
            throw new BusinessException(AiErrorCode.AI_GENERATION_FAILED);
        }
        // 드물게 "TTS<|endoftext|>"처럼 모델 내부 기호와 깨진 글자가 섞여 온다. 어디까지 정상인지 알 수 없어 쓰지 않는다.
        if (text.contains(SPECIAL_TOKEN_PREFIX)) {
            log.error("AI 응답에 모델 내부 기호가 섞임");
            throw new BusinessException(AiErrorCode.AI_GENERATION_FAILED);
        }
        return text;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResponsesResult(String status, List<OutputItem> output) {

        String outputText() {
            if (output == null) {
                return "";
            }
            return output.stream()
                    .map(OutputItem::content)
                    .filter(Objects::nonNull)
                    .flatMap(List::stream)
                    .filter(content -> CONTENT_OUTPUT_TEXT.equals(content.type()) && content.text() != null)
                    .map(OutputContent::text)
                    .collect(Collectors.joining())
                    .strip();
        }
    }

    // 추론 항목처럼 content가 없는 출력도 함께 온다.
    @JsonIgnoreProperties(ignoreUnknown = true)
    record OutputItem(List<OutputContent> content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OutputContent(String type, String text) {
    }
}
