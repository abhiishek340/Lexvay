package com.lexvay.privacy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Explicit SQL over the three append-only privacy tables (V037). Nothing here updates or deletes. */
@Repository
public class PrivacyRepository {

    private final JdbcClient jdbc;

    public PrivacyRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insertEvent(UUID tenantId, UUID documentId, PrivacyEventKind kind, List<String> reasons, UUID actor) {
        jdbc.sql("INSERT INTO document_privacy_event (tenant_id, document_id, kind, reasons, created_by) "
                        + "VALUES (:tenantId, :documentId, :kind, :reasons, :actor)")
                .param("tenantId", tenantId).param("documentId", documentId).param("kind", kind.name())
                .param("reasons", reasons.toArray(String[]::new)).param("actor", actor)
                .update();
    }

    /** The newest event of the document, or empty when it has none (clean). */
    public Optional<PrivacyState> state(UUID documentId) {
        return jdbc.sql("SELECT kind, reasons FROM document_privacy_event WHERE document_id = :documentId ORDER BY seq DESC LIMIT 1")
                .param("documentId", documentId)
                .query((rs, i) -> new PrivacyState(PrivacyEventKind.valueOf(rs.getString("kind")),
                        List.of((String[]) rs.getArray("reasons").getArray())))
                .optional();
    }

    /** Whether the document is held, by the same predicate search, prompts and packages use. */
    public boolean held(UUID documentId) {
        return jdbc.sql("SELECT " + DocumentPrivacy.held("d") + " FROM document d WHERE d.id = :documentId")
                .param("documentId", documentId).query(Boolean.class).optional().orElse(false);
    }

    /** The tenant's settings in force: the newest row, or none set. */
    public PrivacySettings settings() {
        return jdbc.sql("SELECT id_masks, staff_email_domains FROM tenant_privacy_setting ORDER BY seq DESC LIMIT 1")
                .query((rs, i) -> new PrivacySettings(List.of((String[]) rs.getArray("id_masks").getArray()),
                        List.of((String[]) rs.getArray("staff_email_domains").getArray())))
                .optional().orElse(PrivacySettings.NONE);
    }

    public void insertSettings(UUID tenantId, PrivacySettings settings, UUID actor) {
        jdbc.sql("INSERT INTO tenant_privacy_setting (tenant_id, id_masks, staff_email_domains, created_by) "
                        + "VALUES (:tenantId, :masks, :domains, :actor)")
                .param("tenantId", tenantId).param("masks", settings.studentIdMasks().toArray(String[]::new))
                .param("domains", settings.staffEmailDomains().toArray(String[]::new)).param("actor", actor)
                .update();
    }

    public void insertAttestation(UUID tenantId, UUID documentId, UUID actor) {
        jdbc.sql("INSERT INTO document_attestation (tenant_id, document_id, created_by) VALUES (:tenantId, :documentId, :actor)")
                .param("tenantId", tenantId).param("documentId", documentId).param("actor", actor).update();
    }
}
