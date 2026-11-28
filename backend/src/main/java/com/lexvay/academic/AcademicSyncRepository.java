package com.lexvay.academic;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
public class AcademicSyncRepository {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final RowMapper<AcademicSync> sync;

    public AcademicSyncRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.sync = (rs, i) -> new AcademicSync(rs.getObject("id", UUID.class), rs.getObject("job_id", UUID.class),
                AcademicSync.Status.valueOf(rs.getString("status")), rs.getString("export_id"), rs.getString("mode"),
                rs.getObject("generated_at", OffsetDateTime.class), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getString("error"),
                json.readValue(rs.getString("report"), MAP));
    }

    /**
     * Records the outcome of a sync under {@code id}, which a completed sync chose before it applied the export, because the
     * references it created name it (V034). The manifest facts are null when the manifest could not be read.
     */
    public void insert(UUID id, UUID tenantId, UUID sourceId, UUID jobId, AcademicSync.Status status, String exportId, String mode,
                       OffsetDateTime generatedAt, OffsetDateTime startedAt, String error, Map<String, Object> report) {
        jdbc.sql("INSERT INTO academic_sync (id, tenant_id, source_id, job_id, status, export_id, mode, generated_at, started_at, error, report) "
                        + "VALUES (:id, :tenantId, :sourceId, :jobId, :status, :exportId, :mode, :generatedAt, :startedAt, :error, :report)")
                .param("id", id).param("tenantId", tenantId).param("sourceId", sourceId).param("jobId", jobId)
                .param("status", status.name()).param("exportId", exportId).param("mode", mode).param("generatedAt", generatedAt)
                .param("startedAt", startedAt).param("error", error)
                .param("report", json.writeValueAsString(report), Types.OTHER).update();
    }

    /** The newest syncs of a source, newest first, from {@code academic_sync_latest_idx}. */
    public List<AcademicSync> latest(UUID sourceId, int limit) {
        return jdbc.sql("SELECT id, job_id, status, export_id, mode, generated_at, started_at, finished_at, error, report::text AS report "
                        + "FROM academic_sync WHERE source_id = :sourceId ORDER BY finished_at DESC, id DESC LIMIT :limit")
                .param("sourceId", sourceId).param("limit", limit).query(sync).list();
    }
}
