package com.lexvay.academic;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AcademicSourceRepository {

    private static final String COLUMNS = """
            s.id, s.label, s.kind, s.program_scope, s.schedule_minutes, s.active, s.drop_path, s.sftp_host, s.sftp_port,
            s.sftp_user, s.sftp_directory, s.host_key_fingerprint, s.private_key_env, s.last_attempt_at, s.last_success_at,
            s.last_error, s.consecutive_failures, s.checkpoint_export_id, s.checkpoint_generated_at, s.next_sync_at, s.created_at""";

    /**
     * Queues one SYNC_ACADEMIC_SOURCE job for every source the {@code %s} predicate selects, unless one is already QUEUED
     * or RUNNING for it. One statement, so the dedupe and the insert cannot interleave with themselves. Public so the
     * index-usage check can run {@code EXPLAIN} on exactly what the application runs.
     */
    public static final String ENQUEUE = """
            INSERT INTO job (tenant_id, type, entity_id, payload, created_by)
            SELECT s.tenant_id, 'SYNC_ACADEMIC_SOURCE', s.id, jsonb_build_object('academicSourceId', s.id), CAST(:createdBy AS uuid)
            FROM academic_source s
            WHERE %s
              AND NOT EXISTS (SELECT 1 FROM job j WHERE j.type = 'SYNC_ACADEMIC_SOURCE' AND j.status IN ('QUEUED', 'RUNNING')
                              AND j.entity_id = s.id)
            RETURNING id""";

    /** The predicate of {@link #ENQUEUE} for the scheduler: active sources whose next sync has come. Public like it. */
    public static final String DUE = "s.active AND s.next_sync_at <= now()";

    private final JdbcClient jdbc;
    private final Clock clock;

    public AcademicSourceRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public void insert(UUID id, UUID tenantId, String label, AcademicSourceKind kind, List<String> programScope, int scheduleMinutes,
                       AcademicSource.Connection connection, UUID createdBy) {
        jdbc.sql("""
                INSERT INTO academic_source (id, tenant_id, label, kind, program_scope, schedule_minutes, drop_path, sftp_host,
                                             sftp_port, sftp_user, sftp_directory, host_key_fingerprint, private_key_env, created_by)
                VALUES (:id, :tenantId, :label, :kind, CAST(:scope AS text[]), :schedule, :dropPath, :host, :port, :user,
                        :directory, :fingerprint, :keyEnv, :createdBy)""")
                .param("id", id).param("tenantId", tenantId).param("label", label).param("kind", kind.name())
                .param("scope", programScope == null ? null : programScope.toArray(String[]::new)).param("schedule", scheduleMinutes)
                .param("dropPath", connection.dropPath()).param("host", connection.host()).param("port", connection.port())
                .param("user", connection.user()).param("directory", connection.remoteDirectory())
                .param("fingerprint", connection.hostKeyFingerprint()).param("keyEnv", connection.privateKeyEnv())
                .param("createdBy", createdBy).update();
    }

    public Optional<AcademicSource> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM academic_source s WHERE s.id = :id").param("id", id).query(this::map).optional();
    }

    public List<AcademicSource> list() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM academic_source s ORDER BY s.label, s.created_at, s.id").query(this::map).list();
    }

    public boolean updateOperation(UUID id, boolean active, int scheduleMinutes) {
        return jdbc.sql("UPDATE academic_source SET active = :active, schedule_minutes = :schedule WHERE id = :id")
                .param("active", active).param("schedule", scheduleMinutes).param("id", id).update() == 1;
    }

    /**
     * Records a sync that read the export successfully and schedules the next one. A new {@code checkpoint} moves the
     * checkpoint; null leaves it, for an export that was already applied. Call it as the last write of the sync's
     * transaction, so the checkpoint is committed with everything it stands for.
     */
    public void recordSuccess(UUID id, AcademicSource.Checkpoint checkpoint) {
        jdbc.sql("""
                UPDATE academic_source
                SET last_attempt_at = now(), last_success_at = now(), last_error = NULL, consecutive_failures = 0,
                    next_sync_at = now() + schedule_minutes * interval '1 minute',
                    checkpoint_export_id = coalesce(:exportId, checkpoint_export_id),
                    checkpoint_generated_at = coalesce(:generatedAt, checkpoint_generated_at)
                WHERE id = :id""")
                .param("exportId", checkpoint == null ? null : checkpoint.exportId())
                .param("generatedAt", checkpoint == null ? null : checkpoint.generatedAt()).param("id", id).update();
    }

    /** Records a sync that failed for good: the reason, one more failure in a row, and the next attempt at the schedule. */
    public void recordFailure(UUID id, String error) {
        jdbc.sql("""
                UPDATE academic_source
                SET last_attempt_at = now(), last_error = :error, consecutive_failures = consecutive_failures + 1,
                    next_sync_at = now() + schedule_minutes * interval '1 minute'
                WHERE id = :id""")
                .param("error", error).param("id", id).update();
    }

    /** Queues a sync of one source for the current tenant; empty when one is already queued or running. */
    public Optional<UUID> enqueueSync(UUID id, UUID createdBy) {
        return jdbc.sql(ENQUEUE.formatted("s.id = :id")).param("id", id).param("createdBy", createdBy)
                .query(UUID.class).optional();
    }

    /**
     * Queues a sync for every active source that is due, in every tenant, under the transaction-local worker flag
     * (D-013, V029). Returns how many jobs were queued.
     */
    @Transactional
    public int enqueueDue() {
        jdbc.sql("SELECT set_config('lexvay.worker', 'on', true)").query().singleRow();
        return jdbc.sql(ENQUEUE.formatted(DUE)).param("createdBy", null).query(UUID.class).list().size();
    }

    private AcademicSource map(ResultSet rs, int row) throws SQLException {
        Array scope = rs.getArray("program_scope");
        AcademicSourceKind kind = AcademicSourceKind.valueOf(rs.getString("kind"));
        String exportId = rs.getString("checkpoint_export_id");
        return new AcademicSource(rs.getObject("id", UUID.class), rs.getString("label"), kind,
                scope == null ? null : List.of((String[]) scope.getArray()), rs.getInt("schedule_minutes"), rs.getBoolean("active"),
                new AcademicSource.Connection(rs.getString("drop_path"), rs.getString("sftp_host"), rs.getObject("sftp_port", Integer.class),
                        rs.getString("sftp_user"), rs.getString("sftp_directory"), rs.getString("host_key_fingerprint"),
                        rs.getString("private_key_env")),
                health(rs),
                exportId == null ? null : new AcademicSource.Checkpoint(exportId, rs.getObject("checkpoint_generated_at", OffsetDateTime.class)),
                rs.getObject("next_sync_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }

    private AcademicSource.Health health(ResultSet rs) throws SQLException {
        OffsetDateTime lastSuccessAt = rs.getObject("last_success_at", OffsetDateTime.class);
        int failures = rs.getInt("consecutive_failures");
        AcademicSourceHealth status = AcademicSourceHealth.of(
                new AcademicSourceHealth.Facts(failures, lastSuccessAt, rs.getInt("schedule_minutes")), OffsetDateTime.now(clock));
        return new AcademicSource.Health(rs.getObject("last_attempt_at", OffsetDateTime.class), lastSuccessAt, rs.getString("last_error"),
                failures, status);
    }
}
