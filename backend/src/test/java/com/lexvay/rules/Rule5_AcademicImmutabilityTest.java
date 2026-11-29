package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.academic.AcademicSource;
import com.lexvay.academic.AcademicSourceKind;
import com.lexvay.academic.AcademicSourceRepository;
import com.lexvay.academic.AcademicSync;
import com.lexvay.academic.AcademicSyncRepository;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.DatabaseAccess;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Product rule 5 for academic exports: refs, tombstones and sync reports are never changed or removed, and a source only
 * changes how it is run, its health and its checkpoint, never where it reads from.
 */
class Rule5_AcademicImmutabilityTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired AcademicSourceRepository sources;
    @Autowired AcademicSyncRepository syncs;
    /** The schema owner: it holds every privilege, so only the trigger refuses an UPDATE or DELETE (the service's role cannot even try, SEC-5). */
    JdbcClient jdbc;
    @Autowired
    void useOwner(DatabaseAccess access) {
        jdbc = access.owner();
    }

    TestTenants.TenantWithUsers tenant;
    UUID sourceId;
    UUID syncId;

    @BeforeEach
    void setUp() {
        tenant = tenants.create("academic-immutable");
        TenantContext.runAs(tenant.tenantId(), () -> {
            sourceId = UUID.randomUUID();
            sources.insert(sourceId, tenant.tenantId(), "Export", AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection("folder", null, null, null, null, null, null), null);
            jdbc.sql("INSERT INTO external_ref (tenant_id, source_id, kind, external_id, entity_id) VALUES (:t, :s, 'PROGRAM', 'P1', :e)")
                    .param("t", tenant.tenantId()).param("s", sourceId).param("e", UUID.randomUUID()).update();
            jdbc.sql("INSERT INTO academic_tombstone (tenant_id, source_id, kind, external_id, entity_id, export_id) VALUES (:t, :s, 'PROGRAM', 'P1', :e, 'x')")
                    .param("t", tenant.tenantId()).param("s", sourceId).param("e", UUID.randomUUID()).update();
            syncId = UUID.randomUUID();
            syncs.insert(syncId, tenant.tenantId(), sourceId, UUID.randomUUID(), AcademicSync.Status.COMPLETED, "x", "FULL",
                    OffsetDateTime.now(), OffsetDateTime.now(), null, Map.of());
        });
    }

    private int update(String sql) {
        return TenantContext.runAs(tenant.tenantId(), () -> jdbc.sql(sql).param("id", sourceId).param("sync", syncId).update());
    }

    @ParameterizedTest(name = "UPDATE academic_source SET {0}")
    @ValueSource(strings = {"drop_path = 'elsewhere'", "label = 'Renamed'", "kind = 'SFTP'", "program_scope = ARRAY['P2']",
            "sftp_host = 'files.example.test'", "host_key_fingerprint = 'SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA'"})
    void whereASourceReadsFromCannotBeChanged(String assignment) {
        assertThatThrownBy(() -> update("UPDATE academic_source SET " + assignment + " WHERE id = :id")).hasMessageContaining("may change on academic_source");
    }

    @Test
    void howASourceIsRunAndItsHealthAndCheckpointCanChange() {
        assertThat(update("UPDATE academic_source SET active = false, schedule_minutes = 120 WHERE id = :id")).isEqualTo(1);
        assertThat(update("UPDATE academic_source SET last_attempt_at = now(), last_success_at = now(), last_error = 'x', consecutive_failures = 2, "
                + "next_sync_at = now() + interval '1 hour' WHERE id = :id")).isEqualTo(1);
        assertThat(update("UPDATE academic_source SET checkpoint_export_id = 'e', checkpoint_generated_at = now() WHERE id = :id")).isEqualTo(1);
    }

    @Test
    void aSourceCannotBeDeleted() {
        assertThatThrownBy(() -> update("DELETE FROM academic_source WHERE id = :id")).hasMessageContaining("immutable");
    }

    @Test
    void aRefATombstoneAndASyncReportAreNeverChangedOrRemoved() {
        for (String sql : new String[] {
                "UPDATE external_ref SET entity_id = gen_random_uuid() WHERE source_id = :id", "DELETE FROM external_ref WHERE source_id = :id",
                "UPDATE academic_tombstone SET export_id = 'y' WHERE source_id = :id", "DELETE FROM academic_tombstone WHERE source_id = :id",
                "UPDATE academic_sync SET status = 'FAILED', error = 'x' WHERE id = :sync", "UPDATE academic_sync SET report = '{}' WHERE id = :sync",
                "DELETE FROM academic_sync WHERE id = :sync"}) {
            assertThatThrownBy(() -> update(sql)).as(sql).hasMessageContaining("immutable");
        }
    }

    @Test
    void aConnectionThatDoesNotMatchItsKindCannotBeStored() {
        TenantContext.runAs(tenant.tenantId(), () -> {
            assertThatThrownBy(() -> sources.insert(UUID.randomUUID(), tenant.tenantId(), "Both", AcademicSourceKind.DROP_FOLDER, null, 60,
                    new AcademicSource.Connection("folder", "files.example.test", 22, "u", "/x", "SHA256:" + "A".repeat(43), "LEXVAY_ACADEMIC_KEY_X"), null))
                    .hasMessageContaining("academic_source_connection_matches_kind");
            assertThatThrownBy(() -> sources.insert(UUID.randomUUID(), tenant.tenantId(), "None", AcademicSourceKind.SFTP, null, 60,
                    new AcademicSource.Connection(null, null, null, null, null, null, null), null))
                    .hasMessageContaining("academic_source_connection_matches_kind");
            return null;
        });
    }

    @Test
    void aSyncThatFailedNeedsItsReasonAndOneThatCompletedHasNone() {
        TenantContext.runAs(tenant.tenantId(), () -> {
            assertThatThrownBy(() -> syncs.insert(UUID.randomUUID(), tenant.tenantId(), sourceId, UUID.randomUUID(), AcademicSync.Status.FAILED, null, null, null,
                    OffsetDateTime.now(), null, Map.of())).hasMessageContaining("academic_sync_error_iff_failed");
            assertThatThrownBy(() -> syncs.insert(UUID.randomUUID(), tenant.tenantId(), sourceId, UUID.randomUUID(), AcademicSync.Status.COMPLETED, "x", "FULL",
                    OffsetDateTime.now(), OffsetDateTime.now(), "an error", Map.of())).hasMessageContaining("academic_sync_error_iff_failed");
            return null;
        });
    }
}
