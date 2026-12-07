package io.github.shtaigen.reshima;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * PostgreSQL for tests, the same image as docker-compose.yml (ADR-002).
 * Container as a bean with a service connection: Spring Boot 4.2 reference,
 * "Testing > Testcontainers" (docs.spring.io/spring-boot/reference/testing/testcontainers.html).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:18.7"));
    }
}
