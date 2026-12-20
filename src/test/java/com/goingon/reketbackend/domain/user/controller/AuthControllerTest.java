package com.goingon.reketbackend.domain.user.controller;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import com.goingon.reketbackend.global.security.jwt.JwtProvider;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 회원가입·로그인 API 통합 테스트.
 * 보안 필터(공개 경로), 입력 검증, 실제 MySQL(Testcontainers) 저장까지 확인한다.
 * 각 테스트는 @Transactional로 끝나면 롤백된다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Transactional
class AuthControllerTest {

    private static final String SIGN_UP_URL = "/api/v1/auth/signup";
    private static final String LOGIN_URL = "/api/v1/auth/login";
    private static final String REISSUE_URL = "/api/v1/auth/reissue";
    private static final String LOGOUT_URL = "/api/v1/auth/logout";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtProvider jwtProvider;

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

    private static String loginBody(String email, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }

    @Test
    @DisplayName("로그인에 성공하면 200과 해당 사용자의 Access 토큰을 반환한다")
    void login() throws Exception {
        User user = User.create("login@reket.com", passwordEncoder.encode("password1!"), "홍길동", "010-1234-5678");
        userMapper.insert(user);

        String response = mockMvc.perform(post(LOGIN_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("login@reket.com", "password1!")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(1800))
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshExpiresIn").value(604800))
                .andReturn().getResponse().getContentAsString();

        String accessToken = JsonPath.read(response, "$.data.accessToken");
        assertThat(jwtProvider.parseUserId(accessToken)).contains(user.getUserId());
    }

    @Test
    @DisplayName("비밀번호가 틀리면 401 INVALID_CREDENTIALS를 반환한다")
    void loginWrongPassword() throws Exception {
        userMapper.insert(User.create("login@reket.com", passwordEncoder.encode("password1!"), "홍길동", "010-1234-5678"));

        mockMvc.perform(post(LOGIN_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("login@reket.com", "wrong-password1!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    @DisplayName("가입되지 않은 이메일이면 비밀번호 오류와 같은 401 INVALID_CREDENTIALS를 반환한다")
    void loginUnknownEmail() throws Exception {
        mockMvc.perform(post(LOGIN_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("nobody@reket.com", "password1!")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("로그인 입력값이 비어 있으면 400 INVALID_INPUT을 반환한다")
    void loginBlankInput() throws Exception {
        mockMvc.perform(post(LOGIN_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody("", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private Long signUpForLogin(String email) {
        User user = User.create(email, passwordEncoder.encode("password1!"), "홍길동", "010-1234-5678");
        userMapper.insert(user);
        return user.getUserId();
    }

    /**
     * 로그인 후 응답의 [accessToken, refreshToken]
     */
    private String[] loginTokens(String email) throws Exception {
        String body = mockMvc.perform(post(LOGIN_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody(email, "password1!")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return new String[]{JsonPath.read(body, "$.data.accessToken"), JsonPath.read(body, "$.data.refreshToken")};
    }

    private static String refreshBody(String refreshToken) {
        return "{\"refreshToken\":\"%s\"}".formatted(refreshToken);
    }

    private org.springframework.test.web.servlet.ResultActions reissue(String refreshToken) throws Exception {
        return mockMvc.perform(post(REISSUE_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(refreshBody(refreshToken)));
    }

    @Test
    @DisplayName("Refresh 토큰으로 재발급하면 새 Access·Refresh를 주고, 사용한 Refresh는 다시 쓸 수 없다 (rotation)")
    void reissueRotatesRefreshToken() throws Exception {
        Long userId = signUpForLogin("reissue@reket.com");
        String oldRefresh = loginTokens("reissue@reket.com")[1];

        String body = reissue(oldRefresh)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(1800))
                .andExpect(jsonPath("$.data.refreshExpiresIn").value(604800))
                .andReturn().getResponse().getContentAsString();
        String newAccess = JsonPath.read(body, "$.data.accessToken");
        String newRefresh = JsonPath.read(body, "$.data.refreshToken");

        assertThat(newRefresh).isNotEqualTo(oldRefresh);
        assertThat(jwtProvider.parseUserId(newAccess)).contains(userId);

        reissue(oldRefresh)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        reissue(newRefresh)
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("기기별 다중 로그인: 로그인마다 다른 Refresh 토큰이고, 한 기기 로그아웃은 다른 기기에 영향이 없다")
    void multiDeviceLogout() throws Exception {
        signUpForLogin("multi@reket.com");
        String laptopRefresh = loginTokens("multi@reket.com")[1];
        String phoneRefresh = loginTokens("multi@reket.com")[1];
        assertThat(laptopRefresh).isNotEqualTo(phoneRefresh);

        mockMvc.perform(post(LOGOUT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(phoneRefresh)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        reissue(phoneRefresh)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
        reissue(laptopRefresh)
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("없는 Refresh 토큰으로 재발급하면 401 INVALID_REFRESH_TOKEN")
    void reissueUnknownToken() throws Exception {
        reissue("not-a-real-refresh-token")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("Refresh 토큰이 비어 있으면 재발급·로그아웃 모두 400 INVALID_INPUT")
    void blankRefreshToken() throws Exception {
        reissue("")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mockMvc.perform(post(LOGOUT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(" ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("이미 없는 토큰으로 로그아웃해도 200 (여러 번 눌러도 안전)")
    void logoutIsIdempotent() throws Exception {
        mockMvc.perform(post(LOGOUT_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody("already-gone-token")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("로그아웃하면 그 기기의 Access 토큰은 즉시 401이 되고, 다른 기기의 Access 토큰은 계속 쓸 수 있다")
    void logoutBlocksAccessTokenImmediately() throws Exception {
        signUpForLogin("blacklist@reket.com");
        String[] laptop = loginTokens("blacklist@reket.com");
        String[] phone = loginTokens("blacklist@reket.com");

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + phone[0]))
                .andExpect(status().isOk());

        mockMvc.perform(post(LOGOUT_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + phone[0])
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(phone[1])))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + phone[0]))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + laptop[0]))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("만료·위조된 Access 토큰을 헤더에 넣고 로그아웃해도 Refresh는 삭제되고 200")
    void logoutWithInvalidAccessHeader() throws Exception {
        signUpForLogin("invalid-access@reket.com");
        String refresh = loginTokens("invalid-access@reket.com")[1];

        mockMvc.perform(post(LOGOUT_URL)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(refreshBody(refresh)))
                .andExpect(status().isOk());

        reissue(refresh).andExpect(status().isUnauthorized());
    }
}
