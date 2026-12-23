package com.goingon.reketbackend.global.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 관리 포트가 서비스 포트와 분리돼 있지 않으면 앱이 뜨지 않는다 (#96, #98 리뷰).
 * ActuatorEndpointsTest는 관리 포트를 0으로 덮어써서 이 경우를 확인하지 못하므로 따로 확인한다.
 */
class ManagementPortGuardTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(ManagementPortGuard.class);

    @Test
    @DisplayName("관리 포트가 서비스 포트와 다르면 뜬다")
    void differentPorts() {
        runner.withPropertyValues("server.port=8080", "management.server.port=9090")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    @DisplayName("관리 포트가 서비스 포트와 같으면 뜨지 않는다")
    void samePort() {
        runner.withPropertyValues("server.port=8080", "management.server.port=8080")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("서비스 포트와 같습니다"));
    }

    @Test
    @DisplayName("서비스 포트를 지정하지 않았을 때 관리 포트가 기본 서비스 포트(8080)와 같으면 뜨지 않는다")
    void sameAsDefaultServerPort() {
        runner.withPropertyValues("management.server.port=8080")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("관리 포트를 지정하지 않으면 뜨지 않는다 (Actuator가 서비스 포트에 붙으므로)")
    void missingManagementPort() {
        runner.withPropertyValues("server.port=8080")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("management.server.port가 없습니다"));
    }

    @Test
    @DisplayName("테스트처럼 두 포트를 모두 0(빈 포트 아무거나)으로 주면 뜬다")
    void bothRandomPorts() {
        runner.withPropertyValues("server.port=0", "management.server.port=0")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
