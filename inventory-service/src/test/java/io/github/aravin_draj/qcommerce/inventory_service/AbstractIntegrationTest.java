package io.github.aravin_draj.qcommerce.inventory_service;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for integration and concurrency tests.
 * Starts a single shared PostgreSQL 16 Testcontainer once per JVM so Spring Boot's
 * cached test contexts never lose their database port across multiple test classes.
 * Flyway migrations (V1__init.sql, etc.) run automatically on context startup.
 */
@SpringBootTest
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("darkstore_inventory")
            .withUsername("postgres")
            .withPassword("postgres");

    static {
        POSTGRES.start();
    }
}