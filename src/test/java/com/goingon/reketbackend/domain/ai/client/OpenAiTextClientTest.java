package com.goingon.reketbackend.domain.ai.client;

import com.goingon.reketbackend.domain.ai.config.AiProperties;
import com.goingon.reketbackend.domain.ai.exception.AiErrorCode;
import com.goingon.reketbackend.global.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * 실제 AI를 부르지 않고 요청 형식과 응답 해석만 확인한다.
 */
class OpenAiTextClientTest {

    private static final AiProperties PROPERTIES = new AiProperties("secret-key", "https://ai.test/v1", "test-model",
            Duration.ofSeconds(1), Duration.ofSeconds(1), 700, 30);

    private MockRestServiceServer server;
    private OpenAiTextClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(PROPERTIES.baseUrl());
        server = MockRestServiceServer.bindTo(builder).build();
        client = new OpenAiTextClient(builder.build(), PROPERTIES);
    }

    @Test
    @DisplayName("모델·규칙·입력·토큰 한도를 보내고, 추론 항목을 건너뛰고 글만 돌려준다")
    void sendsRequestAndReadsText() {
        server.expect(requestTo("https://ai.test/v1/responses"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer secret-key"))
                .andExpect(jsonPath("$.model").value("test-model"))
                .andExpect(jsonPath("$.instructions").value("규칙"))
                .andExpect(jsonPath("$.input").value("입력"))
                .andExpect(jsonPath("$.max_output_tokens").value(700))
                .andExpect(jsonPath("$.store").value(false))
                .andRespond(json("""
                        {"id":"resp_1","status":"completed","output":[
                          {"type":"reasoning","summary":[]},
                          {"type":"message","content":[{"type":"output_text","text":" 달콤한 모찌예요. ","annotations":[]}]}
                        ]}"""));

        assertThat(client.generate("규칙", "입력")).isEqualTo("달콤한 모찌예요.");
        server.verify();
    }

    @Test
    @DisplayName("토큰 한도에 걸려 중간에 끊긴 글은 쓰지 않는다")
    void rejectsIncompleteResponse() {
        assertFails(json("""
                {"status":"incomplete","output":[{"content":[{"type":"output_text","text":"달콤한"}]}]}"""));
    }

    @Test
    @DisplayName("완료됐지만 글이 없으면 실패로 본다")
    void rejectsEmptyText() {
        assertFails(json("""
                {"status":"completed","output":[{"content":[{"type":"refusal","refusal":"안 됩니다"}]}]}"""));
    }

    @Test
    @DisplayName("모델 내부 기호가 섞인 깨진 글은 쓰지 않는다")
    void rejectsSpecialToken() {
        assertFails(json("""
                {"status":"completed","output":[{"content":[{"type":"output_text","text":"확인해요.\\n- TTS<|endoftext|>"}]}]}"""));
    }

    @Test
    @DisplayName("인증 실패·크레딧 부족·서버 오류와 JSON이 아닌 응답은 모두 AI_GENERATION_FAILED다")
    void mapsHttpErrors() {
        assertFails(withStatus(HttpStatus.UNAUTHORIZED));
        assertFails(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertFails(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        assertFails(withSuccess("<html></html>", MediaType.TEXT_HTML));
    }

    @Test
    @DisplayName("응답이 늦어 시간이 초과되면 AI_GENERATION_FAILED다")
    void mapsTimeout() {
        assertFails(withException(new SocketTimeoutException("read timed out")));
    }

    @Test
    @DisplayName("설정을 문자열로 바꿔도 키가 드러나지 않는다")
    void hidesKey() {
        assertThat(PROPERTIES.toString()).doesNotContain("secret-key");
    }

    private void assertFails(ResponseCreator response) {
        server.reset();
        server.expect(requestTo("https://ai.test/v1/responses")).andRespond(response);
        assertThatThrownBy(() -> client.generate("규칙", "입력"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(AiErrorCode.AI_GENERATION_FAILED));
    }

    private static ResponseCreator json(String body) {
        return withSuccess(body, MediaType.APPLICATION_JSON);
    }
}
