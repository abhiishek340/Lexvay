package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.DatabaseAccess;
import com.lexvay.common.SchemaFixtures;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.privacy.PrivacyEventKind;
import com.lexvay.privacy.PrivacyRepository;
import com.lexvay.privacy.PrivacySettings;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 5 for the privacy tables: events, settings and attestations are appended and never changed or removed. */
class Rule5_PrivacyImmutabilityTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired SchemaFixtures fixtures;
    @Autowired PrivacyRepository privacy;
    /** The schema owner: it holds every privilege, so only the trigger refuses an UPDATE or DELETE (the service's role cannot even try, SEC-5). */
    JdbcClient jdbc;

    @Autowired
    void useOwner(DatabaseAccess access) {
        jdbc = access.owner();
    }

    UUID tenantId;
    UUID documentId;
    UUID adminId;

    @BeforeEach
    void setUp() {
        var t = tenants.create("privacy-immutable");
        tenantId = t.tenantId();
        adminId = t.admin().id();
        documentId = fixtures.insertChain(tenantId, adminId).documentId();
        TenantContext.runAs(tenantId, () -> {
            privacy.insertEvent(tenantId, documentId, PrivacyEventKind.SCREEN_FLAGGED, List.of("SSN_SHAPE"), null);
            privacy.insertSettings(tenantId, new PrivacySettings(List.of("U#######"), List.of("example.edu")), adminId);
            privacy.insertAttestation(tenantId, documentId, adminId);
            return null;
        });
    }

    private void rejected(String sql) {
        assertThatThrownBy(() -> TenantContext.runAs(tenantId, () -> jdbc.sql(sql).param("d", documentId).update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Lexvay");
    }

    @ParameterizedTest(name = "UPDATE document_privacy_event SET {0}")
    @ValueSource(strings = {"kind = 'CONFIRMED_CLEAN'", "reasons = '{}'", "document_id = gen_random_uuid()"})
    void anEventCannotBeChanged(String assignment) {
        rejected("UPDATE document_privacy_event SET " + assignment + " WHERE document_id = :d");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "DELETE FROM document_privacy_event WHERE document_id = :d",
            "UPDATE tenant_privacy_setting SET staff_email_domains = '{}' WHERE created_by IS NOT NULL AND :d IS NOT NULL",
            "DELETE FROM tenant_privacy_setting WHERE :d IS NOT NULL",
            "UPDATE document_attestation SET created_by = created_by WHERE document_id = :d",
            "DELETE FROM document_attestation WHERE document_id = :d"})
    void nothingIsChangedOrRemoved(String sql) {
        rejected(sql);
    }

    @Test
    void theNewestEventIsTheStateAndTheOldOnesStay() {
        TenantContext.runAs(tenantId, () -> {
            privacy.insertEvent(tenantId, documentId, PrivacyEventKind.CONFIRMED_CLEAN, List.of("SSN_SHAPE"), adminId);
            return null;
        });
        assertThat(TenantContext.runAs(tenantId, () -> privacy.state(documentId).orElseThrow().kind()))
                .isEqualTo(PrivacyEventKind.CONFIRMED_CLEAN);
        assertThat(TenantContext.runAs(tenantId, () -> jdbc.sql("SELECT count(*) FROM document_privacy_event WHERE document_id = :d")
                .param("d", documentId).query(Long.class).single())).isEqualTo(2);
    }

    @Test
    void aFlaggedEventNamesItsReasons() {
        assertThatThrownBy(() -> TenantContext.runAs(tenantId, () -> {
            privacy.insertEvent(tenantId, documentId, PrivacyEventKind.SCREEN_FLAGGED, List.of(), null);
            return null;
        })).isInstanceOf(DataAccessException.class);
    }

    @Test
    void aDocumentCanBeAttestedOnce() {
        assertThatThrownBy(() -> TenantContext.runAs(tenantId, () -> {
            privacy.insertAttestation(tenantId, documentId, adminId);
            return null;
        })).isInstanceOf(DataAccessException.class);
    }

    @Test
    void theNewestSettingsAreTheOnesInForce() {
        TenantContext.runAs(tenantId, () -> {
            privacy.insertSettings(tenantId, new PrivacySettings(List.of(), List.of("other.edu")), adminId);
            return null;
        });
        assertThat(TenantContext.runAs(tenantId, privacy::settings).staffEmailDomains()).containsExactly("other.edu");
    }
}
