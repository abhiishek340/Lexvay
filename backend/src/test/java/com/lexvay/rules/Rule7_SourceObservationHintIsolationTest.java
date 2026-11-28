package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.rule.LegalStatus;
import com.lexvay.rule.source.AccessStatus;
import com.lexvay.rule.source.CheckFinding;
import com.lexvay.rule.source.CheckOutcome;
import com.lexvay.rule.source.CreateRuleSourceRequest;
import com.lexvay.rule.source.ObservedDates;
import com.lexvay.rule.source.RuleSourceRepository;
import com.lexvay.rule.source.RuleSourceService;
import com.lexvay.rule.source.SourceObservationHintRepository;
import com.lexvay.rule.source.profile.DateHint;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 7 for the dates a source states (RG-3): another tenant, or none, sees and writes no hint. */
class Rule7_SourceObservationHintIsolationTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired RuleSourceService service;
    @Autowired RuleSourceRepository sources;
    @Autowired SourceObservationHintRepository hints;
    @Autowired JdbcClient jdbc;

    TestTenants.TenantWithUsers a;
    TestTenants.TenantWithUsers b;
    UUID checkOfA;

    private static ObservedDates dates() {
        return new ObservedDates("99999", LegalStatus.PROPOSED,
                List.of(new DateHint(HintKind.EFFECTIVE, LocalDate.of(2099, 7, 1), "Effective 7/1/2099", 0, 18)));
    }

    @BeforeEach
    void setUp() {
        a = tenants.create("hints-a");
        b = tenants.create("hints-b");
        checkOfA = TenantContext.runAs(a.tenantId(), () -> {
            UUID source = service.register(new CreateRuleSourceRequest("UT", "LICENSE", "A's source", "https://rules.example.test/a.html", 24));
            UUID check = sources.insertCheck(a.tenantId(), source, OffsetDateTime.now(), AccessStatus.UNREVIEWED,
                    new CheckFinding(CheckOutcome.UNCHANGED, 200, null, null, null, null, null, null, null));
            hints.insert(a.tenantId(), check, dates());
            return check;
        });
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM source_observation_hint").query(Long.class).single();
    }

    @Test
    void anotherTenantSeesNoHint() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThat(count()).isZero();
            assertThat(hints.forRuleVersions(List.of(UUID.randomUUID()))).isEmpty();
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), this::count)).isOne();
    }

    @Test
    void noTenantFailsClosed() {
        TenantContext.runWithoutTenant(() -> {
            assertThat(count()).isZero();
            assertThatThrownBy(() -> hints.insert(a.tenantId(), checkOfA, dates())).isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void aTenantCannotWriteAHintForAnotherTenant() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThatThrownBy(() -> hints.insert(a.tenantId(), checkOfA, dates())).isInstanceOf(DataAccessException.class);
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), this::count)).isOne();
    }
}
