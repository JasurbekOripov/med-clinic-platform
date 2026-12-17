package uz.medclinic.clinic.support

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * The test database: a PostgreSQL container (Docker), unless `clinic.test.external-db=true`
 * (env `CLINIC_TEST_EXTERNAL_DB=true`) points the tests at a PostgreSQL 17 already running, given by the usual
 * `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD`. That database must be a throwaway: every test empties it.
 * Used on machines without Docker, such as the clinic server (`deploy/windows/test-backend.ps1`).
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfig {
    @Bean
    @ServiceConnection
    @ConditionalOnProperty(name = ["clinic.test.external-db"], havingValue = "false", matchIfMissing = true)
    fun postgres(): PostgreSQLContainer = PostgreSQLContainer("postgres:17-alpine")
}
