package com.goingon.reketbackend.domain.user.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 내 정보 조회·수정 API 통합 테스트.
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class UserControllerTest {

    private static final String ME_URL = "/api/v1/users/me";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private JwtProvider jwtProvider;

    private User user;
    private String bearer;

    @BeforeEach
    void setUp() {
        user = User.create("me@reket.com", "{bcrypt}hashed", "홍길동", "010-1234-5678");
        userMapper.insert(user);
        bearer = "Bearer " + jwtProvider.createAccessToken(user.getUserId());
    }

    private static String updateBody(String name, String phoneNumber) {
        return """
                {"name":"%s","phoneNumber":"%s"}
                """.formatted(name, phoneNumber);
    }

    @Test
    @DisplayName("토큰의 사용자 정보를 200으로 조회한다")
    void getMyInfo() throws Exception {
        mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").value(user.getUserId()))
                .andExpect(jsonPath("$.data.email").value("me@reket.com"))
                .andExpect(jsonPath("$.data.name").value("홍길동"))
                .andExpect(jsonPath("$.data.phoneNumber").value("010-1234-5678"))
                .andExpect(jsonPath("$.data.password").doesNotExist());
    }

    @Test
    @DisplayName("토큰 없이 조회하면 401 UNAUTHORIZED를 반환한다")
    void getMyInfoWithoutToken() throws Exception {
        mockMvc.perform(get(ME_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("토큰의 사용자가 없으면 401 UNAUTHORIZED를 반환한다")
    void getMyInfoUnknownUser() throws Exception {
        String unknown = "Bearer " + jwtProvider.createAccessToken(Long.MAX_VALUE);

        mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, unknown))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("이름과 전화번호를 수정하면 200으로 바뀐 정보를 반환하고 이메일·비밀번호는 그대로다")
    void updateMyInfo() throws Exception {
        mockMvc.perform(patch(ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody("김철수", "010-9876-5432")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("김철수"))
                .andExpect(jsonPath("$.data.phoneNumber").value("010-9876-5432"))
                .andExpect(jsonPath("$.data.email").value("me@reket.com"));

        User saved = userMapper.findById(user.getUserId()).orElseThrow();
        assertThat(saved.getName()).isEqualTo("김철수");
        assertThat(saved.getPhoneNumber()).isEqualTo("010-9876-5432");
        assertThat(saved.getEmail()).isEqualTo("me@reket.com");
        assertThat(saved.getPassword()).isEqualTo("{bcrypt}hashed");

        mockMvc.perform(get(ME_URL).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(jsonPath("$.data.name").value("김철수"));
    }

    @Test
    @DisplayName("요청 본문에 email이 있어도 무시하고 바꾸지 않는다")
    void updateMyInfoIgnoresEmail() throws Exception {
        mockMvc.perform(patch(ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"김철수\",\"phoneNumber\":\"010-9876-5432\",\"email\":\"hacked@reket.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.email").value("me@reket.com"));

        assertThat(userMapper.findById(user.getUserId()).orElseThrow().getEmail()).isEqualTo("me@reket.com");
    }

    @Test
    @DisplayName("토큰 없이 수정하면 401 UNAUTHORIZED를 반환하고 바꾸지 않는다")
    void updateMyInfoWithoutToken() throws Exception {
        mockMvc.perform(patch(ME_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody("김철수", "010-9876-5432")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        assertThat(userMapper.findById(user.getUserId()).orElseThrow().getName()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("토큰의 사용자가 없으면 수정 시 401 UNAUTHORIZED를 반환한다")
    void updateMyInfoUnknownUser() throws Exception {
        String unknown = "Bearer " + jwtProvider.createAccessToken(Long.MAX_VALUE);

        mockMvc.perform(patch(ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, unknown)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody("김철수", "010-9876-5432")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @ParameterizedTest(name = "{2}")
    @DisplayName("수정 입력값이 올바르지 않으면 400 INVALID_INPUT을 반환하고 바꾸지 않는다")
    @CsvSource({
            "'', 010-9876-5432, name",
            "김철수, '', phoneNumber",
            "김철수, 01098765432, phoneNumber"
    })
    void updateMyInfoInvalidInput(String name, String phoneNumber, String invalidField) throws Exception {
        mockMvc.perform(patch(ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody(name, phoneNumber)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.message").value(startsWith(invalidField + ":")));

        assertThat(userMapper.findById(user.getUserId()).orElseThrow().getName()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("이름이 50자를 넘으면 400 INVALID_INPUT을 반환한다")
    void updateMyInfoNameTooLong() throws Exception {
        mockMvc.perform(patch(ME_URL)
                        .header(HttpHeaders.AUTHORIZATION, bearer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateBody("가".repeat(51), "010-9876-5432")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(startsWith("name:")));
    }
}
