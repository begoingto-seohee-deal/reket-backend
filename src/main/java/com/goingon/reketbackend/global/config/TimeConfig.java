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

    /**
     * 마이크로초 단위로 자른 시스템 시계.
     * 나노초까지 있는 시각을 DATETIME(6)에 넣으면 반올림되어, 저장 직후 응답한 시각과 다시 조회한 시각이 달라진다. (#52, #70)
     */
    @Bean
    public Clock clock() {
        return new MicrosecondClock(Clock.system(ZONE_ID));
    }
}
