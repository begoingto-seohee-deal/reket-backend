package com.goingon.reketbackend.global.time;

import com.goingon.reketbackend.TestcontainersConfiguration;
import com.goingon.reketbackend.global.config.TimeConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 서버 기준 시각 API. 서버 시계를 고정해 그 값을 그대로 돌려주는지 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, ServerTimeControllerTest.FixedClockConfig.class})
class ServerTimeControllerTest {

    /** 2026-12-22 10:00:00.123 KST */
    private static final Instant FIXED_NOW = Instant.parse("2026-12-22T01:00:00.123Z");

    @TestConfiguration
    static class FixedClockConfig {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(FIXED_NOW, TimeConfig.ZONE_ID);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("로그인 없이 서버 Clock 기준 현재 시각(밀리초)과 시간대를 돌려준다")
    void serverTime() throws Exception {
        mockMvc.perform(get("/api/v1/time"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.epochMillis").value(FIXED_NOW.toEpochMilli()))
                .andExpect(jsonPath("$.data.zone").value("Asia/Seoul"));
    }

    @Test
    @DisplayName("캐시된 시각으로 보정이 틀어지지 않도록 Cache-Control: no-store를 보낸다")
    void noStore() throws Exception {
        mockMvc.perform(get("/api/v1/time"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    @DisplayName("공개 API라 위조 토큰이 붙어 있어도 막지 않는다")
    void publicWithInvalidToken() throws Exception {
        mockMvc.perform(get("/api/v1/time").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("GET만 공개다. 다른 메서드는 인증이 필요하다")
    void onlyGetIsPublic() throws Exception {
        mockMvc.perform(post("/api/v1/time"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }
}
