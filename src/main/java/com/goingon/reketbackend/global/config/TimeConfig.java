package com.goingon.reketbackend.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 현재 시각은 LocalDateTime.now() 대신 주입받은 Clock으로 구한다.
 * 예: LocalDateTime.now(clock). 테스트에서는 Clock.fixed(...)로 교체한다.
 */
@Configuration
public class TimeConfig {

    public static final ZoneId ZONE_ID = ZoneId.of("Asia/Seoul");

    @Bean
    public Clock clock() {
        return Clock.system(ZONE_ID);
    }
}
