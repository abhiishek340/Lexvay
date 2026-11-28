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
     * A {@code LEFT JOIN} of the oldest tombstone of the record {@code entityExpression} names, as {@code alias}, with the
     * columns {@code export_id} and {@code created_at}. It takes {@code academic_tombstone_entity_idx}, and it yields at
     * most one row, so a record that two ids of the export both withdrew is still one row of the statement.
     */
    public static String join(String kind, String entityExpression, String alias) {
        return "LEFT JOIN LATERAL (SELECT t.export_id, t.created_at FROM academic_tombstone t WHERE t.kind = '" + kind
                + "' AND t.entity_id = " + entityExpression + " ORDER BY t.created_at LIMIT 1) " + alias + " ON true";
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
