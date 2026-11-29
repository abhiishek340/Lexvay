package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.tenant.AppUserRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Product rule 7 after SEC-5 (D-794, D-795): the session settings that used to open cross-tenant reads, {@code lexvay.auth_lookup},
 * {@code lexvay.worker} and {@code lexvay.spend_gate}, can still be set by any statement of the service's role, and open
 * nothing. The only cross-tenant reads left are SECURITY DEFINER functions that answer for the one account asked for, or with
 * ids and counts.
 */
class Rule7_SessionFlagsOpenNothingTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transaction;
    @Autowired AppUserRepository users;

    TestTenants.TenantWithUsers a;
    TestTenants.TenantWithUsers b;

    @BeforeEach
    void setUp() {
        a = tenants.create("flag-a");
        b = tenants.create("flag-b");
    }

    private void withFlag(String flag, Runnable asserts) {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("SELECT set_config(:flag, 'on', true)").param("flag", flag).query().singleRow();
            asserts.run();
        });
    }

    private List<String> hashesOf(UUID tenantId) {
        return jdbc.sql("SELECT password_hash FROM app_user WHERE tenant_id = :t").param("t", tenantId).query(String.class).list();
    }

    @Test
    void settingAuthLookupRevealsNoPasswordHashOfAnyTenant() {
        List<String> hashesOfA = TenantContext.runAs(a.tenantId(), () -> hashesOf(a.tenantId()));
        assertThat(hashesOfA).as("the tenant's own hashes are set").isNotEmpty().doesNotContainNull();

        TenantContext.runWithoutTenant(() -> {
            withFlag("lexvay.auth_lookup", () -> {
                assertThat(jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single()).isZero();
                assertThat(hashesOf(a.tenantId())).isEmpty();
            });
            return null;
        });
        TenantContext.runAs(b.tenantId(), () -> {
            withFlag("lexvay.auth_lookup", () -> {
                assertThat(hashesOf(a.tenantId())).as("the flag opens no other tenant to a signed-in tenant").isEmpty();
                assertThat(hashesOf(b.tenantId())).as("its own rows are what its own policy shows").isNotEmpty();
            });
            return null;
        });
    }

    @Test
    void signInLooksUpTheOneAccountAskedForAndNobodyElse() {
        var found = TenantContext.runWithoutTenant(() -> users.findForLogin(a.admin().email())).orElseThrow();
        assertThat(found.id()).isEqualTo(a.admin().id());
        assertThat(found.tenantId()).isEqualTo(a.tenantId());
        assertThat(found.passwordHash()).isNotBlank();

        assertThat(TenantContext.runWithoutTenant(() -> users.findForLogin("nobody@nowhere.test"))).isEmpty();
        assertThat(TenantContext.runAs(b.tenantId(), () -> users.findForLogin(a.admin().email()))).as("whatever tenant the caller holds").isPresent();
    }

    @Test
    void settingWorkerOpensNoJobAndNoSourceOfAnotherTenant() {
        UUID job = TenantContext.runAs(a.tenantId(), () -> jdbc.sql("INSERT INTO job (tenant_id, type, entity_id) VALUES (:t, 'GENERATE_REPORT', :e) RETURNING id")
                .param("t", a.tenantId()).param("e", UUID.randomUUID()).query(UUID.class).single());
        TenantContext.runAs(b.tenantId(), () -> {
            withFlag("lexvay.worker", () -> {
                assertThat(jdbc.sql("SELECT count(*) FROM job WHERE id = :id").param("id", job).query(Long.class).single()).isZero();
                assertThat(jdbc.sql("UPDATE job SET status = 'FAILED' WHERE id = :id").param("id", job).update()).isZero();
                assertThat(jdbc.sql("SELECT count(*) FROM rule_source").query(Long.class).single()).isZero();
                assertThat(jdbc.sql("SELECT count(*) FROM academic_source").query(Long.class).single()).isZero();
                assertThat(jdbc.sql("SELECT count(*) FROM audit_unsealed WHERE tenant_id = :t").param("t", a.tenantId()).query(Long.class).single()).isZero();
            });
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), () -> jdbc.sql("SELECT status FROM job WHERE id = :id").param("id", job).query(String.class).single()))
                .isEqualTo("QUEUED");
    }

    @Test
    void settingSpendGateOpensNoModelCallOfAnotherTenant() {
        TenantContext.runAs(b.tenantId(), () -> {
            withFlag("lexvay.spend_gate", () ->
                    assertThat(jdbc.sql("SELECT count(*) FROM llm_call WHERE tenant_id <> :t").param("t", b.tenantId()).query(Long.class).single()).isZero());
            return null;
        });
    }

    @Test
    void theFunctionsAreTheOnlyDoorsAndAreOwnedByTheRoleNobodyLogsInAs() {
        List<Map<String, Object>> functions = jdbc.sql("""
                SELECT p.proname, r.rolname AS owner, r.rolcanlogin AS can_login, p.proconfig::text AS config
                FROM pg_proc p JOIN pg_roles r ON r.oid = p.proowner
                WHERE p.pronamespace = 'public'::regnamespace AND p.prosecdef""").query().listOfRows();

        assertThat(functions).extracting(f -> f.get("proname")).contains("auth_find_login", "auth_find_setup_code", "worker_claim_job",
                "worker_queued_job_count", "worker_enqueue_due_rule_sources", "worker_enqueue_due_academic_sources", "audit_tenants_with_queue",
                "worker_enqueue_rule_expiry", "spend_gate_metered_usage", "source_host_reserve", "source_host_hold", "source_host_fresh_robots", "source_host_save_robots");
        assertThat(functions).allSatisfy(f -> {
            assertThat(f.get("owner")).isEqualTo("lexvay_definer");
            assertThat(f.get("can_login")).isEqualTo(false);
            assertThat((String) f.get("config")).as("search_path is pinned for %s", f.get("proname")).contains("search_path=pg_catalog, pg_temp");
        });
        assertThat(jdbc.sql("SELECT count(*) FROM pg_policies WHERE qual LIKE '%current_setting%' OR with_check LIKE '%current_setting%'")
                .query(Long.class).single()).as("no policy reads a session setting directly any more").isZero();
    }
}
