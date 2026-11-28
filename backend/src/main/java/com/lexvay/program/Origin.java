package com.lexvay.program;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Where an academic export brought a record in from (AC-2c): the source, and the export of the sync that created it.
 * {@code exportId} is null for a record that an export created before the reference named its sync (V034): its origin is
 * the source alone, and nothing guesses the export. A view carries this, or null for a record a person created.
 */
public record Origin(UUID sourceId, String sourceLabel, String exportId) {

    /**
     * A {@code LEFT JOIN} of the first reference to the record {@code entityExpression} names (a record has one, except a
     * pathway group an export replaced, which is a new record), as {@code alias}, with the columns {@code source_id},
     * {@code label} and {@code export_id}. It takes {@code external_ref_entity_idx}, and it yields at most one row.
     */
    public static String join(String kind, String entityExpression, String alias) {
        return "LEFT JOIN LATERAL (SELECT r.source_id, s.label, y.export_id FROM external_ref r "
                + "JOIN academic_source s ON s.id = r.source_id LEFT JOIN academic_sync y ON y.id = r.academic_sync_id "
                + "WHERE r.kind = '" + kind + "' AND r.entity_id = " + entityExpression + " ORDER BY r.seq LIMIT 1) " + alias + " ON true";
    }

    /** The columns {@link #join} added under {@code alias}; null when no export created the record. */
    public static Origin read(ResultSet rs, String alias) throws SQLException {
        UUID sourceId = rs.getObject(alias + "_source_id", UUID.class);
        return sourceId == null ? null : new Origin(sourceId, rs.getString(alias + "_label"), rs.getString(alias + "_export_id"));
    }

    /** The select list for the columns of {@link #join}, named so that {@link #read} finds them. */
    public static String columns(String alias) {
        return alias + ".source_id AS " + alias + "_source_id, " + alias + ".label AS " + alias + "_label, "
                + alias + ".export_id AS " + alias + "_export_id";
    }

    /** The columns of {@link #columns}, for a {@code GROUP BY}. */
    public static String groupBy(String alias) {
        return alias + ".source_id, " + alias + ".label, " + alias + ".export_id";
    }
}
