package uz.medclinic.vendor.support

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * The test database: a PostgreSQL container (Docker), unless `vendor.test.external-db=true`
 * (env `VENDOR_TEST_EXTERNAL_DB=true`) points the tests at a throwaway PostgreSQL 17 already running, given by
 * `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` (`deploy/windows/test-backend.ps1 -Project vendor`).
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfig {
    @Bean
    @ServiceConnection
    @ConditionalOnProperty(name = ["vendor.test.external-db"], havingValue = "false", matchIfMissing = true)
    fun postgres(): PostgreSQLContainer = PostgreSQLContainer("postgres:17-alpine")
}
