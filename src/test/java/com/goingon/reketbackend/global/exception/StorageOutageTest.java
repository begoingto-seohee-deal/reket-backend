package com.goingon.reketbackend.global.exception;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.domain.user.entity.User;
import com.goingon.reketbackend.domain.user.mapper.UserMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 실제로 Redis·MySQL 컨테이너를 멈춘 뒤, 공통 형식의 503으로 빠르게 실패하는지 검증한다. (#22)
 * <p>
 * 컨테이너를 멈추므로 다른 테스트와 컨텍스트(=컨테이너)를 공유하면 안 된다.
 * 전용 속성으로 별도 컨텍스트를 만들고, 끝나면 버린다(@DirtiesContext).
 * Redis를 먼저, DB를 마지막에 멈춘다.
 */
@SpringBootTest(properties = "reket.test.isolated-context=storage-outage")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StorageOutageTest {

    /** 기본값(DB 30초)이면 넘는 시간. 설정(DB 3초, Redis 2초)에 여유를 둔 상한 */
    private static final Duration FAIL_FAST_LIMIT = Duration.ofSeconds(10);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private MySQLContainer mysqlContainer;

    @Autowired
    @Qualifier("redisContainer")
    private GenericContainer<?> redisContainer;

    private long elapsedMillis(Runnable call) {
        long start = System.nanoTime();
        call.run();
        return Duration.ofNanos(System.nanoTime() - start).toMillis();
    }

    private ResultActions perform(org.springframework.test.web.servlet.RequestBuilder request) {
        try {
            return mockMvc.perform(request);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @Order(1)
    @DisplayName("Redis가 멈추면 로그인은 10초 안에 503 SERVICE_UNAVAILABLE (공통 형식)")
    void redisDown() {
        userMapper.insert(User.create("outage@reket.com", passwordEncoder.encode("password1!"),
                "홍길동", "010-1234-5678"));
        redisContainer.stop();

        ResultActions[] result = new ResultActions[1];
        long elapsed = elapsedMillis(() -> result[0] = perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"outage@reket.com\",\"password\":\"password1!\"}")));

        expectServiceUnavailable(result[0]);
        assertThat(elapsed).isLessThan(FAIL_FAST_LIMIT.toMillis());
    }

    @Test
    @Order(2)
    @DisplayName("MySQL이 멈추면 트랜잭션 시작 실패도 10초 안에 503 SERVICE_UNAVAILABLE (공통 형식)")
    void databaseDown() {
        mysqlContainer.stop();

        ResultActions[] result = new ResultActions[1];
        long elapsed = elapsedMillis(() -> result[0] = perform(get("/api/v1/categories")));

        expectServiceUnavailable(result[0]);
        assertThat(elapsed).isLessThan(FAIL_FAST_LIMIT.toMillis());
    }

    private static void expectServiceUnavailable(ResultActions result) {
        try {
            result.andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
