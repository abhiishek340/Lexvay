package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 7 for the privacy tables: another tenant, or no tenant, sees and writes none of them. */
class Rule7_PrivacyIsolationTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired SchemaFixtures fixtures;
    @Autowired PrivacyRepository privacy;
    @Autowired JdbcClient jdbc;

    TestTenants.TenantWithUsers a;
    TestTenants.TenantWithUsers b;
    UUID documentOfA;

    @BeforeEach
    void setUp() {
        a = tenants.create("privacy-a");
        b = tenants.create("privacy-b");
        documentOfA = fixtures.insertChain(a.tenantId(), a.admin().id()).documentId();
        TenantContext.runAs(a.tenantId(), () -> {
            privacy.insertEvent(a.tenantId(), documentOfA, PrivacyEventKind.SCREEN_FLAGGED, List.of("SSN_SHAPE"), null);
            privacy.insertSettings(a.tenantId(), new PrivacySettings(List.of("U#######"), List.of("a.edu")), a.admin().id());
            privacy.insertAttestation(a.tenantId(), documentOfA, a.admin().id());
            return null;
        });
    }

    private long rows() {
        return jdbc.sql("SELECT (SELECT count(*) FROM document_privacy_event) + (SELECT count(*) FROM tenant_privacy_setting)"
                + " + (SELECT count(*) FROM document_attestation)").query(Long.class).single();
    }

    @Test
    void anotherTenantSeesNothingOfThisOne() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThat(rows()).isZero();
            assertThat(privacy.state(documentOfA)).isEmpty();
            assertThat(privacy.held(documentOfA)).isFalse();
            assertThat(privacy.settings()).isEqualTo(PrivacySettings.NONE);
            return null;
        });
        TenantContext.runAs(a.tenantId(), () -> {
            assertThat(privacy.held(documentOfA)).isTrue();
            assertThat(privacy.settings().staffEmailDomains()).containsExactly("a.edu");
            return null;
        });
    }

    @Test
    void aTenantCannotWriteForAnotherTenant() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThatThrownBy(() -> privacy.insertEvent(a.tenantId(), documentOfA, PrivacyEventKind.CONFIRMED_CLEAN, List.of("SSN_SHAPE"), null))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> privacy.insertSettings(a.tenantId(), PrivacySettings.NONE, b.admin().id()))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> privacy.insertAttestation(a.tenantId(), documentOfA, b.admin().id()))
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), () -> privacy.state(documentOfA).orElseThrow().kind()))
                .isEqualTo(PrivacyEventKind.SCREEN_FLAGGED);
    }

    @Test
    void noTenantFailsClosed() {
        TenantContext.runWithoutTenant(() -> {
            assertThat(rows()).isZero();
            assertThatThrownBy(() -> privacy.insertEvent(a.tenantId(), documentOfA, PrivacyEventKind.CONFIRMED_CLEAN, List.of("SSN_SHAPE"), null))
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
    }
}
