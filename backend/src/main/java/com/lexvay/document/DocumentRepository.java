package com.lexvay.document;

import com.lexvay.privacy.DocumentPrivacy;
import com.lexvay.privacy.PrivacyState;
import com.lexvay.program.CourseRepository;
import com.lexvay.program.Origin;
import com.lexvay.program.Withdrawal;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {

    /** The first two are null for a document that no export created or withdrew; {@code privacy} for one that never had a privacy event. */
    public record Provenance(Withdrawal withdrawn, Origin origin, PrivacyState privacy) {
    }

    private static final String COLUMNS = "id, program_id, course_version_id, filename, sha256, storage_key, kind, created_at, created_by";

    private static final RowMapper<Document> DOCUMENT = (rs, i) -> new Document(
            rs.getObject("id", UUID.class),
            rs.getObject("program_id", UUID.class),
            rs.getObject("course_version_id", UUID.class),
            rs.getString("filename"),
            rs.getString("sha256"),
            rs.getString("storage_key"),
            DocumentKind.valueOf(rs.getString("kind")),
            rs.getObject("created_at", java.time.OffsetDateTime.class),
            rs.getObject("created_by", UUID.class));

    private static final RowMapper<DocumentPage> PAGE = (rs, i) -> new DocumentPage(
            rs.getObject("id", UUID.class),
            rs.getObject("document_id", UUID.class),
            rs.getInt("page_number"),
            rs.getString("text"),
            rs.getInt("char_start"),
            rs.getInt("char_end"),
            TextSource.valueOf(rs.getString("text_source")),
            rs.getObject("ocr_confidence", Double.class));

    private static final String PAGE_COLUMNS = "id, document_id, page_number, text, char_start, char_end, text_source, "
            + "CAST(ocr_confidence AS double precision) AS ocr_confidence";

    private final JdbcClient jdbc;

    public DocumentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID tenantId, UUID programId, UUID courseVersionId, String filename, String sha256,
                       String storageKey, DocumentKind kind, UUID createdBy) {
        jdbc.sql("INSERT INTO document (id, tenant_id, program_id, course_version_id, filename, sha256, storage_key, kind, created_by) "
                        + "VALUES (:id, :tenantId, :programId, :courseVersionId, :filename, :sha256, :storageKey, :kind, :createdBy)")
                .param("id", id).param("tenantId", tenantId).param("programId", programId)
                .param("courseVersionId", courseVersionId).param("filename", filename).param("sha256", sha256)
                .param("storageKey", storageKey).param("kind", kind.name()).param("createdBy", createdBy)
                .update();
    }

    public Optional<Document> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE id = :id").param("id", id).query(DOCUMENT).optional();
    }

    public Optional<Document> findDuplicate(UUID programId, String sha256) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE program_id IS NOT DISTINCT FROM :programId AND sha256 = :sha256")
                .param("programId", programId).param("sha256", sha256).query(DOCUMENT).optional();
    }

    public List<Document> findByProgram(UUID programId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document WHERE program_id = :programId ORDER BY created_at, id")
                .param("programId", programId).query(DOCUMENT).list();
    }

    /**
     * One statement: the program's documents with course, catalog year and page count. Rule text has no program, so
     * it never appears. The supersession check uses the unique index on {@code course_version.supersedes_id}.
     */
    public List<DocumentService.ProgramDocumentView> viewsByProgram(UUID programId) {
        return jdbc.sql("""
                SELECT d.id, d.filename, d.kind, d.course_version_id, c.code AS course_code, c.title AS course_title,
                       cv.catalog_year, cv.required AS course_required, d.created_at,
                       (SELECT count(*) FROM document_page p WHERE p.document_id = d.id) AS page_count,
                       (cv.id IS NULL OR NOT %s) AS current, %s, %s, %s
                FROM document d
                %s
                %s
                %s
                LEFT JOIN course_version cv ON cv.id = d.course_version_id
                LEFT JOIN course c ON c.id = cv.course_id
                WHERE d.program_id = :programId
                ORDER BY c.code NULLS FIRST, cv.catalog_year DESC NULLS FIRST, d.filename, d.id
                """.formatted(CourseRepository.SUPERSEDED, Withdrawal.columns("w"), Origin.columns("o"), DocumentPrivacy.columns("pv"),
                Withdrawal.join("DOCUMENT", "d.id", "w"), Origin.join("DOCUMENT", "d.id", "o"), DocumentPrivacy.join("d", "pv")))
                .param("programId", programId)
                .query((rs, i) -> new DocumentService.ProgramDocumentView(rs.getObject("id", UUID.class), rs.getString("filename"),
                        DocumentKind.valueOf(rs.getString("kind")), rs.getObject("course_version_id", UUID.class),
                        rs.getString("course_code"), rs.getString("course_title"), rs.getString("catalog_year"),
                        rs.getObject("course_required", Boolean.class), rs.getInt("page_count"), rs.getBoolean("current"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class), Withdrawal.read(rs, "w"), Origin.read(rs, "o"),
                        DocumentPrivacy.read(rs, "pv")))
                .list();
    }

    /** What an academic export did to the document and where it came from, in one statement from the two entity indexes. */
    public Provenance provenance(UUID documentId) {
        return jdbc.sql("SELECT " + Withdrawal.columns("w") + ", " + Origin.columns("o") + ", " + DocumentPrivacy.columns("pv") + " FROM document d "
                        + Withdrawal.join("DOCUMENT", "d.id", "w") + " " + Origin.join("DOCUMENT", "d.id", "o") + " "
                        + DocumentPrivacy.join("d", "pv") + " WHERE d.id = :id")
                .param("id", documentId)
                .query((rs, i) -> new Provenance(Withdrawal.read(rs, "w"), Origin.read(rs, "o"), DocumentPrivacy.read(rs, "pv")))
                .single();
    }

    /** The documents of a course version that no academic export withdrew (AC-2b). */
    public List<Document> findByCourseVersion(UUID courseVersionId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM document d WHERE d.course_version_id = :cv AND NOT "
                        + Withdrawal.exists("DOCUMENT", "d.id") + " ORDER BY d.created_at, d.id")
                .param("cv", courseVersionId).query(DOCUMENT).list();
    }

    /**
     * Idempotent: a retried ingest does not duplicate or overwrite pages, and a page's hidden spans (SEC-11) are written
     * beside it, once. A span is stored only for a page whose stored text is the text it was found in.
     *
     * @return the pages inserted: 0 or 1
     */
    public int insertPage(UUID tenantId, UUID documentId, ExtractedPage page, UUID createdBy) {
        int inserted = jdbc.sql("INSERT INTO document_page (tenant_id, document_id, page_number, text, char_start, char_end, text_source, ocr_confidence, created_by) "
                        + "VALUES (:tenantId, :documentId, :pageNumber, :text, :charStart, :charEnd, :textSource, :ocrConfidence, :createdBy) "
                        + "ON CONFLICT (document_id, page_number) DO NOTHING")
                .param("tenantId", tenantId).param("documentId", documentId).param("pageNumber", page.pageNumber())
                .param("text", page.text()).param("charStart", page.charStart()).param("charEnd", page.charEnd())
                .param("textSource", page.textSource().name()).param("ocrConfidence", page.ocrConfidence())
                .param("createdBy", createdBy)
                .update();
        if (!page.hiddenSpans().isEmpty()) {
            insertHiddenSpans(tenantId, documentId, page);
        }
        return inserted;
    }

    private void insertHiddenSpans(UUID tenantId, UUID documentId, ExtractedPage page) {
        List<HiddenSpan> spans = page.hiddenSpans();
        jdbc.sql("""
                INSERT INTO document_page_hidden_span (tenant_id, document_page_id, char_start, char_end, reason)
                SELECT :tenantId, p.id, s.char_start, s.char_end, s.reason
                FROM document_page p
                CROSS JOIN unnest(CAST(:starts AS integer[]), CAST(:ends AS integer[]), CAST(:reasons AS text[]))
                           AS s(char_start, char_end, reason)
                WHERE p.document_id = :documentId AND p.page_number = :pageNumber AND p.text = :text
                ON CONFLICT (document_page_id, char_start, char_end, reason) DO NOTHING
                """)
                .param("tenantId", tenantId).param("documentId", documentId).param("pageNumber", page.pageNumber())
                .param("text", page.text())
                .param("starts", spans.stream().mapToInt(HiddenSpan::charStart).toArray())
                .param("ends", spans.stream().mapToInt(HiddenSpan::charEnd).toArray())
                .param("reasons", spans.stream().map(span -> span.reason().name()).toArray(String[]::new))
                .update();
    }

    /** The runs of a page's text that a person cannot see, in page order; one statement served by the unique key. */
    public List<HiddenSpan> hiddenSpans(UUID documentId, int pageNumber) {
        return jdbc.sql("""
                SELECT s.char_start, s.char_end, s.reason
                FROM document_page p
                JOIN document_page_hidden_span s ON s.document_page_id = p.id
                WHERE p.document_id = :documentId AND p.page_number = :pageNumber
                ORDER BY s.char_start, s.char_end, s.reason
                """).param("documentId", documentId).param("pageNumber", pageNumber)
                .query((rs, i) -> new HiddenSpan(rs.getInt("char_start"), rs.getInt("char_end"),
                        HiddenSpan.Reason.valueOf(rs.getString("reason"))))
                .list();
    }

    /** A page's OCR result as it was checkpointed, with the DPI it was rendered at. */
    public record OcrCheckpoint(int pageNumber, OcrPage page, int renderDpi) {
    }

    /** Every OCR checkpoint of a document, in one statement served by the primary key. */
    public List<OcrCheckpoint> ocrCheckpoints(UUID documentId) {
        return jdbc.sql("SELECT page_number, text, CAST(mean_confidence AS double precision) AS mean_confidence, render_dpi "
                        + "FROM document_ocr_page WHERE document_id = :documentId")
                .param("documentId", documentId)
                .query((rs, i) -> new OcrCheckpoint(rs.getInt("page_number"),
                        new OcrPage(rs.getString("text"), rs.getDouble("mean_confidence")), rs.getInt("render_dpi")))
                .list();
    }

    /** Idempotent: a checkpoint that exists is kept. A page without words stores no confidence. */
    public int insertOcrCheckpoint(UUID tenantId, UUID documentId, int pageNumber, OcrPage page, int renderDpi) {
        return jdbc.sql("INSERT INTO document_ocr_page (tenant_id, document_id, page_number, text, mean_confidence, render_dpi) "
                        + "VALUES (:tenantId, :documentId, :pageNumber, :text, :meanConfidence, :renderDpi) "
                        + "ON CONFLICT (document_id, page_number) DO NOTHING")
                .param("tenantId", tenantId).param("documentId", documentId).param("pageNumber", pageNumber)
                .param("text", page.text()).param("meanConfidence", page.isNothing() ? null : page.meanConfidence(), Types.NUMERIC)
                .param("renderDpi", renderDpi)
                .update();
    }

    public List<DocumentPage> pages(UUID documentId) {
        return jdbc.sql("SELECT " + PAGE_COLUMNS + " FROM document_page "
                        + "WHERE document_id = :documentId ORDER BY page_number")
                .param("documentId", documentId).query(PAGE).list();
    }

    /** One page with its document and course context, in a single statement. */
    public Optional<PageWithContext> pageWithContext(UUID documentId, int pageNumber) {
        return jdbc.sql("""
                SELECT d.id, d.filename, d.kind, d.sha256, c.code AS course_code, cv.required AS course_required,
                       p.page_number, p.text, p.text_source, CAST(p.ocr_confidence AS double precision) AS ocr_confidence,
                       %s AS held,
                       (SELECT count(*) FROM document_page pc WHERE pc.document_id = d.id) AS page_count
                FROM document d
                JOIN document_page p ON p.document_id = d.id AND p.page_number = :pageNumber
                LEFT JOIN course_version cv ON cv.id = d.course_version_id
                LEFT JOIN course c ON c.id = cv.course_id
                WHERE d.id = :documentId
                """.formatted(DocumentPrivacy.held("d"))).param("documentId", documentId).param("pageNumber", pageNumber)
                .query((rs, i) -> new PageWithContext(rs.getString("sha256"), rs.getBoolean("held"), new DocumentService.PageView(
                        rs.getObject("id", UUID.class), rs.getString("filename"), DocumentKind.valueOf(rs.getString("kind")),
                        rs.getString("course_code"), rs.getObject("course_required", Boolean.class), rs.getInt("page_number"),
                        rs.getInt("page_count"), rs.getString("text"), TextSource.valueOf(rs.getString("text_source")),
                        rs.getObject("ocr_confidence", Double.class), List.of())))
                .optional();
    }

    /** The page as served, plus the document hash that identifies it for caching and whether the privacy screen holds the document. */
    public record PageWithContext(String documentSha256, boolean held, DocumentService.PageView view) {

        PageWithContext withHiddenSpans(List<HiddenSpan> spans) {
            return new PageWithContext(documentSha256, held, view.withHiddenSpans(spans));
        }
    }

    public Optional<DocumentPage> page(UUID documentId, int pageNumber) {
        return jdbc.sql("SELECT " + PAGE_COLUMNS + " FROM document_page "
                        + "WHERE document_id = :documentId AND page_number = :pageNumber")
                .param("documentId", documentId).param("pageNumber", pageNumber).query(PAGE).optional();
    }
}
