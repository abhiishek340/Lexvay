package com.lexvay.privacy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * The one definition of "this document is held for privacy" (PRIV-1), as SQL for every read that hands a document's text
 * to search, a model or a package, and for the views that show it. A document is held when its newest privacy event
 * flagged or withdrew it; with no event it is clean. Search, prompts and packages all use {@link #released}, so the
 * rule cannot drift between them.
 */
public final class DocumentPrivacy {

    private static final String HOLDING_KINDS = "('SCREEN_FLAGGED', 'WITHDRAWN')";

    private DocumentPrivacy() {
    }

    /** True when the document {@code documentAlias} names is held. One index lookup on {@code document_privacy_event_document_idx}. */
    public static String held(String documentAlias) {
        return "coalesce((SELECT e.kind FROM document_privacy_event e WHERE e.document_id = " + documentAlias
                + ".id ORDER BY e.seq DESC LIMIT 1) IN " + HOLDING_KINDS + ", false)";
    }

    /** True when the document may be read by search, a model or a package. */
    public static String released(String documentAlias) {
        return "NOT " + held(documentAlias);
    }

    /** A {@code LEFT JOIN} of the newest privacy event of the document {@code documentAlias} names, as {@code alias}; no row when it has none. */
    public static String join(String documentAlias, String alias) {
        return "LEFT JOIN LATERAL (SELECT e.kind, e.reasons FROM document_privacy_event e WHERE e.document_id = " + documentAlias
                + ".id ORDER BY e.seq DESC LIMIT 1) " + alias + " ON true";
    }

    /** The select list for the columns of {@link #join}, named so that {@link #read} finds them. */
    public static String columns(String alias) {
        return alias + ".kind AS " + alias + "_kind, " + alias + ".reasons AS " + alias + "_reasons";
    }

    /** The columns {@link #join} added under {@code alias}; null when the document has no privacy event. */
    public static PrivacyState read(ResultSet rs, String alias) throws SQLException {
        String kind = rs.getString(alias + "_kind");
        return kind == null ? null : new PrivacyState(PrivacyEventKind.valueOf(kind),
                List.of((String[]) rs.getArray(alias + "_reasons").getArray()));
    }
}
