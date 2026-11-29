package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.SchemaFixtures;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.document.DocumentRepository;
import com.lexvay.document.HiddenSpan;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 7 for the record of hidden text (SEC-11): another tenant, or no tenant, sees and writes none of it. */
class Rule7_HiddenSpanIsolationTest extends AbstractDatabaseTest {

    @Autowired TestTenants tenants;
    @Autowired SchemaFixtures fixtures;
    @Autowired DocumentRepository documents;
    @Autowired JdbcClient jdbc;

    TestTenants.TenantWithUsers a;
    TestTenants.TenantWithUsers b;
    UUID documentOfA;
    UUID pageOfA;

    @BeforeEach
    void setUp() {
        a = tenants.create("span-a");
        b = tenants.create("span-b");
        var chain = fixtures.insertChain(a.tenantId(), a.admin().id());
        documentOfA = chain.documentId();
        pageOfA = chain.pageId();
        TenantContext.runAs(a.tenantId(), () -> jdbc.sql("INSERT INTO document_page_hidden_span (tenant_id, document_page_id, char_start, char_end, reason) "
                + "VALUES (:t, :p, 0, 5, 'TINY_FONT')").param("t", a.tenantId()).param("p", pageOfA).update());
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM document_page_hidden_span").query(Long.class).single();
    }

    @Test
    void anotherTenantSeesNoSpanOfThisOne() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThat(count()).isZero();
            assertThat(documents.hiddenSpans(documentOfA, 1)).isEmpty();
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), () -> documents.hiddenSpans(documentOfA, 1)))
                .containsExactly(new HiddenSpan(0, 5, HiddenSpan.Reason.TINY_FONT));
    }

    @Test
    void aTenantCannotWriteASpanForAnotherTenant() {
        TenantContext.runAs(b.tenantId(), () -> {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO document_page_hidden_span (tenant_id, document_page_id, char_start, char_end, reason) "
                    + "VALUES (:t, :p, 6, 9, 'TINY_FONT')").param("t", a.tenantId()).param("p", pageOfA).update())
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
        assertThat(TenantContext.runAs(a.tenantId(), () -> documents.hiddenSpans(documentOfA, 1))).hasSize(1);
    }

    @Test
    void noTenantFailsClosed() {
        TenantContext.runWithoutTenant(() -> {
            assertThat(count()).isZero();
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO document_page_hidden_span (tenant_id, document_page_id, char_start, char_end, reason) "
                    + "VALUES (:t, :p, 6, 9, 'TINY_FONT')").param("t", a.tenantId()).param("p", pageOfA).update())
                    .isInstanceOf(DataAccessException.class);
            return null;
        });
    }
}
