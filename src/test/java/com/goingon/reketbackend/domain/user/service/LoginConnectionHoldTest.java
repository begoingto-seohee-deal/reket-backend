package com.goingon.reketbackend.domain.user.service;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.dto.request.LoginRequest;
import com.goingon.reketbackend.domain.user.dto.request.SignUpRequest;
import com.goingon.reketbackend.domain.user.dto.response.TokenResponse;
import com.goingon.reketbackend.global.security.jwt.RefreshTokenStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

/**
 * 로그인·토큰 재발급이 BCrypt 비교와 Redis 작업 동안 DB 트랜잭션(커넥션)을 쥐지 않는지 확인한다. (#117)
 *
 * <p>트랜잭션 안에서 하면 로그인이 몰릴 때 커넥션 풀이 고갈돼 503이 난다(k6 S1, #116).
 * 테스트 자체가 트랜잭션을 열면 확인할 수 없어 클래스에 @Transactional을 두지 않고, 만든 사용자는 직접 지운다.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class LoginConnectionHoldTest {

    private static final String PASSWORD = "Test1234!";

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @MockitoSpyBean
    private RefreshTokenStore refreshTokenStore;

    private String email;

    @BeforeEach
    void signUp() {
        email = "hold-" + UUID.randomUUID() + "@example.com";
        userService.signUp(new SignUpRequest(email, PASSWORD, "커넥션", "010-1234-5678"));
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    @Test
    @DisplayName("로그인은 비밀번호를 비교하는 동안 트랜잭션을 열지 않는다")
    void loginDoesNotHoldTransactionWhileMatchingPassword() {
        List<Boolean> transactionActive = recordTransactionOnPasswordMatch();

        TokenResponse tokens = userService.login(new LoginRequest(email, PASSWORD));

        assertThat(tokens.accessToken()).isNotBlank();
        assertThat(transactionActive).containsExactly(false);
    }

    @Test
    @DisplayName("토큰 재발급은 Refresh 토큰을 꺼내는 동안 트랜잭션을 열지 않는다")
    void reissueDoesNotHoldTransactionWhileConsumingRefreshToken() {
        TokenResponse tokens = userService.login(new LoginRequest(email, PASSWORD));
        List<Boolean> transactionActive = new ArrayList<>();
        doAnswer(invocation -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(refreshTokenStore).consume(anyString());

        TokenResponse reissued = userService.reissue(tokens.refreshToken());

        assertThat(reissued.accessToken()).isNotBlank();
        assertThat(transactionActive).containsExactly(false);
    }

    private List<Boolean> recordTransactionOnPasswordMatch() {
        List<Boolean> transactionActive = new ArrayList<>();
        doAnswer(invocation -> {
            transactionActive.add(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwordEncoder).matches(any(), anyString());
        return transactionActive;
    }
}
