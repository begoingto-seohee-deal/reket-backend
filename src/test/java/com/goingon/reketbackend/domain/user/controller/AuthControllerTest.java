package com.goingon.reketbackend.domain.user.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 회원가입 API 통합 테스트.
 * 보안 필터(공개 경로), 입력 검증, 실제 MySQL(Testcontainers) 저장까지 확인한다.
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AuthControllerTest {

    private static final String SIGN_UP_URL = "/api/v1/auth/signup";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private static String body(String email, String password, String name, String phoneNumber) {
        return """
                {"email":"%s","password":"%s","name":"%s","phoneNumber":"%s"}
                """.formatted(email, password, name, phoneNumber);
    }

    @Test
    @DisplayName("인증 없이 회원가입하면 201과 사용자 정보를 반환하고 비밀번호는 해싱해 저장한다")
    void signUp() throws Exception {
        mockMvc.perform(post(SIGN_UP_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("signup@reket.com", "password1!", "홍길동", "010-1234-5678")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").isNumber())
                .andExpect(jsonPath("$.data.email").value("signup@reket.com"))
                .andExpect(jsonPath("$.data.name").value("홍길동"))
                .andExpect(jsonPath("$.data.phoneNumber").value("010-1234-5678"))
                .andExpect(jsonPath("$.data.password").doesNotExist());

        User saved = userMapper.findByEmail("signup@reket.com").orElseThrow();
        assertThat(saved.getPassword()).isNotEqualTo("password1!");
        assertThat(passwordEncoder.matches("password1!", saved.getPassword())).isTrue();
    }

    @Test
    @DisplayName("이미 가입된 이메일이면 409 DUPLICATE_EMAIL을 반환한다")
    void signUpDuplicateEmail() throws Exception {
        userMapper.insert(User.create("dup@reket.com", "hashed", "기존", "010-0000-0000"));

        mockMvc.perform(post(SIGN_UP_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("dup@reket.com", "password1!", "신규", "010-1111-2222")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("DUPLICATE_EMAIL"));
    }

    @ParameterizedTest(name = "{4}")
    @DisplayName("입력값이 올바르지 않으면 400 INVALID_INPUT을 반환한다")
    @CsvSource({
            "not-an-email, password1!, 홍길동, 010-1234-5678, email",
            "'', password1!, 홍길동, 010-1234-5678, email",
            "user@reket.com, short1!, 홍길동, 010-1234-5678, password",
            "user@reket.com, password123, 홍길동, 010-1234-5678, password",
            "user@reket.com, password!!, 홍길동, 010-1234-5678, password",
            "user@reket.com, password1!, '', 010-1234-5678, name",
            "user@reket.com, password1!, 홍길동, 01012345678, phoneNumber",
            "user@reket.com, password1!, 홍길동, 02-123-4567, phoneNumber"
    })
    void signUpInvalidInput(String email, String password, String name, String phoneNumber,
                            String invalidField) throws Exception {
        mockMvc.perform(post(SIGN_UP_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(email, password, name, phoneNumber)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith(invalidField + ":")));

        assertThat(userMapper.findByEmail(email)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("요청 본문을 읽을 수 없으면 400 INVALID_INPUT을 공통 에러 형식으로 반환한다")
    @CsvSource(delimiter = '|', value = {
            "JSON 문법 오류 | {\"email\":\"user@reket.com\" \"password\":",
            "본문 누락 | ''",
            "타입 불일치 | {\"email\":[\"user@reket.com\"],\"password\":\"password1!\",\"name\":\"홍길동\",\"phoneNumber\":\"010-1234-5678\"}"
    })
    void signUpUnreadableBody(String description, String content) throws Exception {
        mockMvc.perform(post(SIGN_UP_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(content))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value("입력값이 올바르지 않습니다."));
    }
}
