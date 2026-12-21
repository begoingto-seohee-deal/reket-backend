package com.goingon.reketbackend.global.exception;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private static final String INTERNAL_DETAIL = "private-detail-PR24";

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ErrorController())
        .setControllerAdvice(new GlobalExceptionHandler())
        .build();

    @ParameterizedTest
    @ValueSource(strings = {"/state", "/argument"})
    @DisplayName("내부 상태와 인자 예외는 상세 메시지 없이 공통 500 응답을 반환한다")
    void hideInternalDetails(String path) throws Exception {
        mvc.perform(get(path))
            .andExpect(status().isInternalServerError())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(content().string(not(containsString(INTERNAL_DETAIL))))
            .andExpect(content().json("""
                {"success":false,"code":"INTERNAL_SERVER_ERROR","message":"서버 내부 오류가 발생했습니다."}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("비즈니스 예외는 지정된 HTTP 상태와 공개 메시지를 유지한다")
    void preserveBusinessError() throws Exception {
        mvc.perform(get("/business"))
            .andExpect(status().isForbidden())
            .andExpect(content().json("""
                {"success":false,"code":"FORBIDDEN","message":"접근 권한이 없습니다."}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("요청 검증 실패 시 필드명과 검증 메시지를 포함한 400 응답을 반환한다")
    void preserveValidationError() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("""
                {"success":false,"code":"INVALID_INPUT","message":"name: 이름은 필수입니다."}
                """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("잘못된 JSON은 파싱 세부 정보 없이 공통 입력 오류를 반환한다")
    void preserveMalformedBodyError() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{"))
            .andExpect(status().isBadRequest())
            .andExpect(content().json("""
                {"success":false,"code":"INVALID_INPUT","message":"입력값이 올바르지 않습니다."}
                """, JsonCompareMode.STRICT));
    }

    record Input(@NotBlank(message = "이름은 필수입니다.") String name) {}

    @RestController
    class ErrorController {

        @GetMapping("/state")
        void state() {
            throw new IllegalStateException(INTERNAL_DETAIL);
        }

        @GetMapping("/argument")
        void argument() {
            throw new IllegalArgumentException(INTERNAL_DETAIL);
        }

        @GetMapping("/business")
        void business() {
            throw new BusinessException(CommonErrorCode.FORBIDDEN, INTERNAL_DETAIL);
        }

        @PostMapping("/validate")
        void validate(@Valid @RequestBody Input input) {}
    }
}
