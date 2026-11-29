package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.SchemaFixtures;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.document.DocumentRepository;
import com.lexvay.document.ExtractedPage;
import com.lexvay.document.HiddenSpan;
import com.lexvay.document.TextSource;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Product rule 5 for the record of hidden text (SEC-11): how a page was read is never changed or removed. */
class Rule5_HiddenSpanImmutabilityTest extends AbstractDatabaseTest {

    static final String TEXT = "Visible words and then some hidden ones.";

    @Autowired TestTenants tenants;
    @Autowired SchemaFixtures fixtures;
    @Autowired DocumentRepository documents;
    @Autowired JdbcClient jdbc;

    UUID tenantId;
    UUID documentId;

    @BeforeEach
    void setUp() {
        var t = tenants.create("span-immutable");
        tenantId = t.tenantId();
        documentId = fixtures.insertChain(tenantId, t.admin().id()).documentId();
        ExtractedPage page = new ExtractedPage(2, TEXT, 100, 100 + TEXT.length(), TextSource.TEXT_LAYER, null,
                List.of(new HiddenSpan(26, 39, HiddenSpan.Reason.BACKGROUND_COLOUR)));
        TenantContext.runAs(tenantId, () -> documents.insertPage(tenantId, documentId, page, t.admin().id()));
    }

    @ParameterizedTest(name = "UPDATE document_page_hidden_span SET {0}")
    @ValueSource(strings = {"char_start = 0", "char_end = 40", "reason = 'TINY_FONT'"})
    void updateIsRejected(String assignment) {
        assertThatThrownBy(() -> TenantContext.runAs(tenantId, () -> jdbc.sql("UPDATE document_page_hidden_span SET " + assignment).update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Lexvay");
    }

    @Test
    void deleteIsRejected() {
        assertThatThrownBy(() -> TenantContext.runAs(tenantId, () -> jdbc.sql("DELETE FROM document_page_hidden_span").update()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Lexvay");
        assertThat(TenantContext.runAs(tenantId, () -> documents.hiddenSpans(documentId, 2))).hasSize(1);
    }

    @Test
    void anIngestThatRunsAgainAddsNothing() {
        ExtractedPage again = new ExtractedPage(2, TEXT, 100, 100 + TEXT.length(), TextSource.TEXT_LAYER, null,
                List.of(new HiddenSpan(26, 39, HiddenSpan.Reason.BACKGROUND_COLOUR)));
        int pages = TenantContext.runAs(tenantId, () -> documents.insertPage(tenantId, documentId, again, null));
        assertThat(pages).isZero();
        assertThat(TenantContext.runAs(tenantId, () -> documents.hiddenSpans(documentId, 2)))
                .containsExactly(new HiddenSpan(26, 39, HiddenSpan.Reason.BACKGROUND_COLOUR));
    }

    @Test
    void spansFoundInOtherTextThanTheStoredPageAreNotStored() {
        ExtractedPage other = new ExtractedPage(2, TEXT + " Changed.", 100, 100 + TEXT.length() + 9, TextSource.TEXT_LAYER, null,
                List.of(new HiddenSpan(0, 7, HiddenSpan.Reason.TINY_FONT)));
        TenantContext.runAs(tenantId, () -> documents.insertPage(tenantId, documentId, other, null));
        assertThat(TenantContext.runAs(tenantId, () -> documents.hiddenSpans(documentId, 2)))
                .containsExactly(new HiddenSpan(26, 39, HiddenSpan.Reason.BACKGROUND_COLOUR));
    }
}
