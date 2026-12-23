package com.goingon.reketbackend.global.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 관리 포트(Actuator)가 서비스 포트와 분리돼 있지 않으면 앱을 띄우지 않는다 (#96).
 *
 * <p>SecurityConfig는 /actuator/**를 토큰 없이 허용한다. 관리 포트가 따로 있을 때만 안전하다.
 * 관리 포트를 지정하지 않거나 서비스 포트와 같게 주면 Actuator가 서비스 포트에 붙어 지표가 밖으로 공개된다.
 * 운영 환경변수(MANAGEMENT_PORT)를 잘못 넣은 경우 배포 단계에서 바로 실패하게 한다.
 * 빈 생성 단계에서 확인하므로 서버가 요청을 받기 전에 멈춘다.
 *
 * <p>포트 0(빈 포트 아무거나, 테스트용)은 서로 다른 포트로 뜨므로 허용한다. -1(관리 서버 끔)도 허용한다.
 */
@Component
public class ManagementPortGuard {

    private static final int DEFAULT_SERVER_PORT = 8080;
    private static final int RANDOM_PORT = 0;

    public ManagementPortGuard(Environment environment) {
        Integer managementPort = environment.getProperty("management.server.port", Integer.class);
        int serverPort = environment.getProperty("server.port", Integer.class, DEFAULT_SERVER_PORT);

        if (managementPort == null) {
            throw new IllegalStateException(
                    "management.server.port가 없습니다. Actuator가 서비스 포트에 노출되므로 관리 포트를 따로 지정하세요.");
        }
        if (managementPort != RANDOM_PORT && managementPort == serverPort) {
            throw new IllegalStateException(
                    "관리 포트(" + managementPort + ")가 서비스 포트와 같습니다. "
                            + "Actuator 지표가 외부에 공개되므로 MANAGEMENT_PORT를 다른 포트로 지정하세요.");
        }
    }
}
