package com.ticketreservation.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 모든 통합 테스트의 공용 베이스.
 * - Testcontainers MySQL을 static으로 띄워 프로세스 내 재사용 (singleton pattern).
 * - 테스트 클래스마다 컨테이너를 새로 띄우면 느려지기 때문.
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

    // withReuse(true)는 로컬 ~/.testcontainers.properties 의 testcontainers.reuse.enable=true 일 때만 작동.
    // CI(GitHub Actions)에서는 기본 비활성이라 매번 새 컨테이너가 뜬다. 로컬 전용 최적화.
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>(
            DockerImageName.parse("mysql:8.0.39"))
            .withDatabaseName("ticket_reservation")
            .withUsername("app")
            .withPassword("app")
            .withReuse(true);

    static {
        MYSQL.start();
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }
}