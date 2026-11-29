package com.lexvay.common;

import org.flywaydb.core.Flyway;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The service only checks the schema: every migration is applied, none is missing or changed (SEC-5, D-792). Spring Boot
 * would otherwise migrate at start-up, which needs the schema owner's credentials, and the service must never hold them.
 * Applying migrations is {@link DatabaseMigration}'s job. Flyway reads its history with the service's own role, which
 * has SELECT on the table and nothing else.
 */
@Configuration(proxyBeanMethods = false)
class FlywayValidationOnly {

    @Bean
    FlywayMigrationStrategy validateOnly() {
        return Flyway::validate;
    }
}
