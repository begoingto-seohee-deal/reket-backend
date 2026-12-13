package com.goingon.reketbackend;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * 통합 테스트용 컨테이너. 이미지 버전과 설정은 docker-compose-dev.yml과 맞춘다.
 * MySQL 초기 스키마는 infra/mysql/init을 그대로 마운트해 개발 DB와 같은 방식으로 적용한다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    MySQLContainer mysqlContainer() {
        return new MySQLContainer(DockerImageName.parse("mysql:8.4"))
                .withCommand("--default-time-zone=+09:00")
                .withCopyFileToContainer(
                        MountableFile.forHostPath("infra/mysql/init"),
                        "/docker-entrypoint-initdb.d/");
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);
    }

}
