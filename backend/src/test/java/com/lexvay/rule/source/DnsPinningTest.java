package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

/**
 * DNS pinning must not fail open without saying so (SEC-14): the application asks the JVM's resolver, when it starts, for a name
 * that only the pinned resolver answers. These tests run where the provider is on the system class path, as the extracted jar,
 * Maven and the image have it, and with a check that failed, as a run from a Spring Boot executable jar would have it.
 */
class DnsPinningTest {

    private static final MonitorSettings SETTINGS = new MonitorSettings("https://monitor.example.test/about", 0, "9.9.9");

    @Test
    void theJvmsResolverIsOursWhereTheProviderIsOnTheSystemClassPath() {
        DnsPinning pinning = new DnsPinning();

        assertThat(pinning.active()).isTrue();
        pinning.requireActive();
        assertThat(new DnsPinningHealthIndicator(pinning).health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void whereTheProviderIsAbsentFetchingIsRefusedWithOneClearError() {
        DnsPinning absent = new DnsPinning(false);

        assertThat(absent.active()).isFalse();
        assertThatThrownBy(absent::requireActive).isInstanceOf(FetchRejected.class)
                .hasMessage("DNS pinning is not active; run from the extracted layers "
                        + "(java -Djarmode=tools -jar app.jar extract, then java -jar the extracted app.jar)");
    }

    @Test
    void whereTheProviderIsAbsentTheHealthReportSaysSo() {
        var health = new DnsPinningHealthIndicator(new DnsPinning(false)).health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("reason", DnsPinning.NOT_ACTIVE);
    }

    @Test
    void whereTheProviderIsAbsentTheSchedulerDoesNotStart() {
        assertThatThrownBy(() -> new RuleSourceScheduler(null, SETTINGS, new DnsPinning(false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("DNS pinning is not active");
    }
}
