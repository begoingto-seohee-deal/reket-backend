package com.goingon.reketbackend.global.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 스케줄러(@Scheduled) 활성화. 배정 보완·만료, 주문 만료 등에서 사용한다.
 * 테스트에서는 백그라운드 실행이 다른 테스트 데이터를 바꾸지 않도록 꺼 둔다. (src/test/resources/config/application.yml)
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "reket.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
