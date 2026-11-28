package com.lexvay.rules;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.academic.AcademicSource;
import com.lexvay.academic.AcademicSourceKind;
import com.lexvay.academic.AcademicSourceRepository;
import com.lexvay.academic.AcademicSyncRepository;
import com.lexvay.academic.AcademicSync;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Product rule 7 for academic sources, their refs, tombstones and sync reports: another tenant, or no tenant, sees and changes nothing. */
class Rule7_AcademicIsolationTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired AcademicSourceRepository sources;
    @Autowired AcademicSyncRepository syncs;
    @Autowired JdbcClient jdbc;
    @Autowired MockMvcTester mvc;

    TestTenants.TenantWithUsers a;
    TestTenants.TenantWithUsers b;
    UUID sourceOfA;

    @BeforeEach
    void setUp() {
        a = tenants.create("academic-a");
        b = tenants.create("academic-b");
        sourceOfA = TenantContext.runAs(a.tenantId(), () -> {
            UUID id = UUID.randomUUID();
            sources.insert(id, a.tenantId(), "A's export", AcademicSourceKind.DROP_FOLDER, List.of("P1"), 60,
                    new AcademicSource.Connection("a", null, null, null, null, null, null), null);
            jdbc.sql("INSERT INTO external_ref (tenant_id, source_id, kind, external_id, entity_id) VALUES (:t, :s, 'PROGRAM', 'P1', :e)")
                    .param("t", a.tenantId()).param("s", id).param("e", UUID.randomUUID()).update();
            jdbc.sql("INSERT INTO academic_tombstone (tenant_id, source_id, kind, external_id, entity_id, export_id) VALUES (:t, :s, 'PROGRAM', 'P1', :e, 'x')")
                    .param("t", a.tenantId()).param("s", id).param("e", UUID.randomUUID()).update();
            syncs.insert(UUID.randomUUID(), a.tenantId(), id, UUID.randomUUID(), AcademicSync.Status.COMPLETED, "x", "FULL", OffsetDateTime.now(), OffsetDateTime.now(),
                    null, Map.of());
            return id;
        });
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private static final List<String> TABLES = List.of("academic_source", "external_ref", "academic_tombstone", "academic_sync");

    @Test
    void anotherTenantSeesNothingOfTheSource() {
        TenantContext.runAs(b.tenantId(), () -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isZero());
            assertThat(sources.list()).isEmpty();
            assertThat(sources.findById(sourceOfA)).isEmpty();
            assertThat(syncs.latest(sourceOfA, 10)).isEmpty();
        });
        TenantContext.runAs(a.tenantId(), () -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isEqualTo(1));
            assertThat(syncs.latest(sourceOfA, 10)).hasSize(1);
        });
    }

    @Test
    void noTenantFailsClosed() {
        TenantContext.runWithoutTenant(() -> {
            TABLES.forEach(table -> assertThat(count(table)).as(table).isZero());
            assertThatThrownBy(() -> sources.insert(UUID.randomUUID(), a.tenantId(), "x", AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection("x", null, null, null, null, null, null), null)).isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void aTenantCannotWriteRowsForAnotherTenant() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO external_ref (tenant_id, source_id, kind, external_id, entity_id) VALUES (:t, :s, 'COURSE', 'C1', :e)")
                    .param("t", a.tenantId()).param("s", sourceOfA).param("e", UUID.randomUUID()).update()).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> syncs.insert(UUID.randomUUID(), a.tenantId(), sourceOfA, UUID.randomUUID(), AcademicSync.Status.FAILED, null, null, null,
                    OffsetDateTime.now(), "x", Map.of())).isInstanceOf(DataAccessException.class);
            assertThat(sources.updateOperation(sourceOfA, false, 60)).isFalse();
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), () -> sources.findById(sourceOfA)).orElseThrow().active()).isTrue();
    }

    @Test
    void theWorkerFlagIsNotSomethingATenantSessionHas() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO job (tenant_id, type, entity_id) VALUES (:t, 'SYNC_ACADEMIC_SOURCE', :entity)")
                    .param("t", a.tenantId()).param("entity", sourceOfA).update()).isInstanceOf(DataAccessException.class);
            return null;
        });
    }

    @Test
    void theApiAnswersNotFoundForAnotherTenantsSource() {
        String base = "/api/v1/academic-sources/" + sourceOfA;

        assertThat(mvc.get().uri("/api/v1/academic-sources").with(user(b.admin())).exchange()).bodyText().isEqualTo("[]");
        assertThat(mvc.get().uri(base + "/syncs").with(user(b.admin())).exchange()).hasStatus(404);
        assertThat(mvc.post().uri(base + "/sync").with(user(b.admin())).with(csrf()).exchange()).hasStatus(404);
        assertThat(mvc.put().uri(base).with(user(b.admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false,\"scheduleMinutes\":60}").exchange()).hasStatus(404);
        assertThat(TenantContext.runAs(a.tenantId(), () -> sources.findById(sourceOfA)).orElseThrow().active()).isTrue();
    }
}
