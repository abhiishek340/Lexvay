package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.DatabaseAccess;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 5 for the dates a source states (RG-3): a hint is appended with its check and never changed or removed (D-578). */
class Rule5_SourceObservationHintImmutabilityTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired RuleSourceService service;
    @Autowired RuleSourceRepository sources;
    @Autowired SourceObservationHintRepository hints;
    /** The schema owner: it holds every privilege, so only the trigger refuses an UPDATE or DELETE (the service's role cannot even try, SEC-5). */
    JdbcClient jdbc;
    @Autowired
    void useOwner(DatabaseAccess access) {
        jdbc = access.owner();
    }

    TestTenants.TenantWithUsers tenant;
    UUID checkId;

    @BeforeEach
    void setUp() {
        tenant = tenants.create("hint-immutable");
        checkId = TenantContext.runAs(tenant.tenantId(), () -> {
            UUID source = service.register(new CreateRuleSourceRequest("UT", "LICENSE", "Source", "https://rules.example.test/a.html", 24));
            UUID check = sources.insertCheck(tenant.tenantId(), source, OffsetDateTime.now(), AccessStatus.UNREVIEWED,
                    new CheckFinding(CheckOutcome.UNCHANGED, 200, null, null, null, null, null, null, null));
            hints.insert(tenant.tenantId(), check, new ObservedDates("99999", LegalStatus.PROPOSED,
                    List.of(new DateHint(HintKind.EFFECTIVE, LocalDate.of(2099, 7, 1), "Effective 7/1/2099", 0, 18))));
            return check;
        });
    }

    private int run(String sql) {
        return TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql(sql).param("id", checkId).update());
    }

    @ParameterizedTest(name = "UPDATE source_observation_hint SET {0}")
    @ValueSource(strings = {"kind = 'REPEALED'", "hint_date = DATE '2000-01-01'", "quote = 'edited'", "start_offset = 1",
            "end_offset = 99", "suggested_status = 'IN_FORCE'", "version_key = 'edited'"})
    void aRowCannotBeUpdated(String assignment) {
        assertThatThrownBy(() -> run("UPDATE source_observation_hint SET " + assignment + " WHERE rule_source_check_id = :id"))
                .hasMessageContaining("immutable");
    }

    @Test
    void aRowCannotBeDeleted() {
        assertThatThrownBy(() -> run("DELETE FROM source_observation_hint WHERE rule_source_check_id = :id")).hasMessageContaining("immutable");
    }

    @Test
    void theDatabaseRefusesAnEmptyQuoteAnUnknownKindAndOffsetsThatDoNotSpanAnything() {
        TenantContext.runAs(tenant.tenantId(), () -> {
            String insert = "INSERT INTO source_observation_hint (tenant_id, rule_source_check_id, kind, hint_date, quote, start_offset, end_offset) "
                    + "VALUES (:t, :c, %s, DATE '2099-07-01', %s, %s, %s)";
            assertThatThrownBy(() -> jdbc.sql(insert.formatted("'EFFECTIVE'", "' '", "0", "5")).param("t", tenant.tenantId()).param("c", checkId).update())
                    .hasMessageContaining("quote");
            assertThatThrownBy(() -> jdbc.sql(insert.formatted("'DETERMINED'", "'x'", "0", "5")).param("t", tenant.tenantId()).param("c", checkId).update())
                    .hasMessageContaining("kind");
            assertThatThrownBy(() -> jdbc.sql(insert.formatted("'EFFECTIVE'", "'x'", "5", "5")).param("t", tenant.tenantId()).param("c", checkId).update())
                    .hasMessageContaining("source_observation_hint_offsets");
            return null;
        });
        assertThat(TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql("SELECT count(*) FROM source_observation_hint").query(Long.class).single()))
                .isOne();
    }
}
