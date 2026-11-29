package com.lexvay.rule.source;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * The {@code dnsPinning} entry of the full health report on the management port (Boot names an indicator after its bean, less the
 * suffix {@code HealthIndicator}). It is not in the readiness group: the application serves people without
 * pinning, and only fetching is refused ({@link DnsPinning}).
 */
@Component
class DnsPinningHealthIndicator implements HealthIndicator {

    private final DnsPinning pinning;

    DnsPinningHealthIndicator(DnsPinning pinning) {
        this.pinning = pinning;
    }

    @Override
    public Health health() {
        return pinning.active() ? Health.up().build() : Health.down().withDetail("reason", DnsPinning.NOT_ACTIVE).build();
    }
}
