package com.goingon.reketbackend.global.config;

import com.goingon.reketbackend.TestcontainersConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Actuator는 관리 포트에서만 열린다 (8.21, #96). 실제 서버를 띄워 두 포트를 HTTP로 확인한다.
 * 운영에서는 /actuator/prometheus가 기본으로 켜져 있다(테스트에서만 꺼져 있어 @AutoConfigureMetrics로 켠다).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "management.server.port=0",
                // 운영처럼 배정 실행기를 스레드 풀로 띄워 실행기 지표(큐 적체)를 확인한다
                "reket.allocation.listener-async=true"
        })
@Import(TestcontainersConfiguration.class)
@AutoConfigureMetrics   // Spring Boot는 테스트에서 지표 내보내기(Prometheus 등)를 끈다. 이 테스트만 켠다
class ActuatorEndpointsTest {

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("관리 포트: health는 토큰 없이 UP이고 구성 상세는 드러내지 않는다")
    void healthOnManagementPort() throws Exception {
        HttpResponse<String> response = get(managementPort, "/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("components");
    }

    @Test
    @DisplayName("관리 포트: Prometheus 지표에 DB 연결 풀·배정 실행기·HTTP·JVM 지표와 앱 태그가 있다")
    void prometheusOnManagementPort() throws Exception {
        // HTTP 지표가 생기고, DB 연결 풀(Hikari)이 시작되도록 DB를 쓰는 API를 한 번 부른다 (풀은 처음 DB를 쓸 때 시작됨)
        get(serverPort, "/api/v1/categories");

        HttpResponse<String> response = get(managementPort, "/actuator/prometheus");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("hikaricp_connections_active")        // #80 연결 고갈 관찰
                .contains("hikaricp_connections_pending")
                .contains("http_server_requests_seconds_bucket") // 응답 시간 분포 (P95·P99)
                .contains("jvm_threads_live_threads")
                // #80 배정 적체. 스레드 풀 실행기는 이름별로 지표가 생긴다(#91 머지 후 notificationPushExecutor도 같은 방식)
                .contains("executor_queued_tasks{application=\"reket-backend\",name=\"allocationExecutor\"")
                .contains("application=\"reket-backend\"");
    }

    @Test
    @DisplayName("서비스 포트에는 Actuator가 보이지 않는다 (지표·헬스 모두)")
    void notExposedOnServerPort() throws Exception {
        assertThat(get(serverPort, "/actuator/prometheus").statusCode()).isIn(401, 404);
        assertThat(get(serverPort, "/actuator/metrics").statusCode()).isIn(401, 404);
        assertThat(get(serverPort, "/actuator/health").statusCode()).isIn(401, 404);
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
