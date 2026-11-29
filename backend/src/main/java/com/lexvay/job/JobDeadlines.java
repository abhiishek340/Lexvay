package com.lexvay.job;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * How long a job may run before the runner stops waiting for it (SEC-14): {@code lexvay.jobs.deadline.fallback}, and for a type
 * that needs more or less, {@code lexvay.jobs.deadline.by-type.<TYPE>}. The shipped values are in {@code application.yml}.
 */
@Validated
@ConfigurationProperties("lexvay.jobs.deadline")
public record JobDeadlines(@DefaultValue("30m") @NotNull Duration fallback, @DefaultValue Map<JobType, Duration> byType) {

    public Duration of(JobType type) {
        return byType.getOrDefault(type, fallback);
    }
}
