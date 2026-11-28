package com.lexvay.academic;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The ids an institution gave its records, and the records it withdrew. Both tables are append-only. */
@Repository
public class ExternalRefRepository {

    /** What an id stands for, in the order the rows were written; {@code version} is set for documents only. */
    public record Ref(RefKind kind, String externalId, Integer version, UUID entityId) {
    }

    public record Tombstone(RefKind kind, String externalId, UUID entityId) {
    }

    private final JdbcClient jdbc;

    public ExternalRefRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Every ref of the source, oldest first, in one statement from the unique index on the source. */
    public List<Ref> refs(UUID sourceId) {
        return jdbc.sql("SELECT kind, external_id, external_version, entity_id FROM external_ref WHERE source_id = :sourceId ORDER BY seq")
                .param("sourceId", sourceId)
                .query((rs, i) -> new Ref(RefKind.valueOf(rs.getString("kind")), rs.getString("external_id"),
                        rs.getObject("external_version", Integer.class), rs.getObject("entity_id", UUID.class)))
                .list();
    }

    /** Writes a ref that the sync {@code syncId} created; the sync's own row is written last in the same transaction (V034). */
    public void insertRef(UUID tenantId, UUID sourceId, UUID syncId, Ref ref) {
        jdbc.sql("INSERT INTO external_ref (tenant_id, source_id, academic_sync_id, kind, external_id, external_version, entity_id) "
                        + "VALUES (:tenantId, :sourceId, :syncId, :kind, :externalId, :version, :entityId)")
                .param("tenantId", tenantId).param("sourceId", sourceId).param("syncId", syncId).param("kind", ref.kind().name())
                .param("externalId", ref.externalId()).param("version", ref.version()).param("entityId", ref.entityId()).update();
    }

    public List<Tombstone> tombstones(UUID sourceId) {
        return jdbc.sql("SELECT kind, external_id, entity_id FROM academic_tombstone WHERE source_id = :sourceId")
                .param("sourceId", sourceId)
                .query((rs, i) -> new Tombstone(RefKind.valueOf(rs.getString("kind")), rs.getString("external_id"),
                        rs.getObject("entity_id", UUID.class)))
                .list();
    }

    public void insertTombstone(UUID tenantId, UUID sourceId, Tombstone tombstone, String exportId) {
        jdbc.sql("INSERT INTO academic_tombstone (tenant_id, source_id, kind, external_id, entity_id, export_id) "
                        + "VALUES (:tenantId, :sourceId, :kind, :externalId, :entityId, :exportId)")
                .param("tenantId", tenantId).param("sourceId", sourceId).param("kind", tombstone.kind().name())
                .param("externalId", tombstone.externalId()).param("entityId", tombstone.entityId()).param("exportId", exportId).update();
    }
}
