package com.lexvay.program;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;

/**
 * An academic export withdrew this record (AC-2, D-604). Nothing is deleted: the record, its versions and its documents
 * stay, and what reads them (an assessment, the pathway) leaves the withdrawn ones out (AC-2b, D-654). A view carries
 * this, or null when nothing withdrew the record.
 */
public record Withdrawal(String exportId, OffsetDateTime at) {

    /**
     * A withdrawal withdraws the institution's record, which means every row of it (AC-2d, D-692). A document has a row for
     * each version the institution gave it, and the tombstone names one of them, so a record is withdrawn when a tombstone
     * exists for the source, kind and external id of any of its {@code external_ref} rows, whichever row the tombstone names.
     * This is the one rule; every read that asks "was this withdrawn?" is built from it. It takes
     * {@code external_ref_entity_idx} for the record and {@code academic_tombstone}'s unique key for the tombstone.
     */
    public static final String SAME_RECORD = "wr.source_id = wt.source_id AND wr.kind = wt.kind AND wr.external_id = wt.external_id";

    /** The rows of a record and its tombstones, as {@code wr} and {@code wt}; add a condition on {@code wr.kind} and {@code wr.entity_id}. */
    public static final String RECORD_TOMBSTONES = "external_ref wr JOIN academic_tombstone wt ON " + SAME_RECORD;

    /**
     * A {@code LEFT JOIN} of the oldest tombstone of the record {@code entityExpression} names, as {@code alias}, with the
     * columns {@code export_id} and {@code created_at}. It yields at most one row, so a record that two ids of the export both
     * withdrew is still one row of the statement.
     */
    public static String join(String kind, String entityExpression, String alias) {
        return "LEFT JOIN LATERAL (SELECT wt.export_id, wt.created_at FROM " + RECORD_TOMBSTONES + " WHERE wr.kind = '" + kind
                + "' AND wr.entity_id = " + entityExpression + " ORDER BY wt.created_at LIMIT 1) " + alias + " ON true";
    }

    /** A condition: an academic export withdrew the record {@code entityExpression} names. */
    public static String exists(String kind, String entityExpression) {
        return "EXISTS (SELECT 1 FROM " + RECORD_TOMBSTONES + " WHERE wr.kind = '" + kind + "' AND wr.entity_id = " + entityExpression + ")";
    }

    /** A scalar sub-select: the export that first withdrew the record {@code entityExpression} names; null when none did. */
    public static String exportId(String kind, String entityExpression) {
        return "(SELECT wt.export_id FROM " + RECORD_TOMBSTONES + " WHERE wr.kind = '" + kind + "' AND wr.entity_id = " + entityExpression
                + " ORDER BY wt.created_at LIMIT 1)";
    }

    /** A scalar sub-select of {@code {exportId, at}} as JSON for the oldest tombstone of the record; null when none. */
    public static String json(String kind, String entityExpression) {
        return "(SELECT jsonb_build_object('exportId', wt.export_id, 'at', wt.created_at) FROM " + RECORD_TOMBSTONES + " WHERE wr.kind = '" + kind
                + "' AND wr.entity_id = " + entityExpression + " ORDER BY wt.created_at LIMIT 1)";
    }

    /** The columns {@link #join} added under {@code alias}; null when the record was not withdrawn. */
    public static Withdrawal read(ResultSet rs, String alias) throws SQLException {
        String exportId = rs.getString(alias + "_export_id");
        return exportId == null ? null : new Withdrawal(exportId, rs.getObject(alias + "_at", OffsetDateTime.class));
    }

    /** The select list for the columns of {@link #join}, named so that {@link #read} finds them. */
    public static String columns(String alias) {
        return alias + ".export_id AS " + alias + "_export_id, " + alias + ".created_at AS " + alias + "_at";
    }
}
