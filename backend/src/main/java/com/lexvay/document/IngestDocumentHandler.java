package com.lexvay.document;

import com.lexvay.audit.AuditService;
import com.lexvay.common.TenantContext;
import com.lexvay.job.Job;
import com.lexvay.job.JobHandler;
import com.lexvay.job.JobResult;
import com.lexvay.job.JobType;
import com.lexvay.job.PermanentJobFailure;
import com.lexvay.privacy.PrivacyService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Pipeline stage 1: extract text per page with offsets and store it, then screen the text for student data (PRIV-1). The
 * screen runs in the same transaction as the pages, so a document it holds is never visible as released. Idempotent.
 */
@Component
public class IngestDocumentHandler implements JobHandler {

    private final DocumentRepository documents;
    private final FileStore files;
    private final TextExtractor extractor;
    private final DocumentOcrCheckpoints checkpoints;
    private final AuditService audit;
    private final PrivacyService privacy;

    public IngestDocumentHandler(DocumentRepository documents, FileStore files, TextExtractor extractor,
                                 DocumentOcrCheckpoints checkpoints, AuditService audit, PrivacyService privacy) {
        this.documents = documents;
        this.files = files;
        this.extractor = extractor;
        this.checkpoints = checkpoints;
        this.audit = audit;
        this.privacy = privacy;
    }

    @Override
    public JobType type() {
        return JobType.INGEST_DOCUMENT;
    }

    @Override
    public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
        UUID documentId = UUID.fromString(String.valueOf(payload.get("documentId")));
        Document document = documents.findById(documentId)
                .orElseThrow(() -> new PermanentJobFailure("Document " + documentId + " not found"));
        byte[] bytes = files.get(document.storageKey());
        UUID tenantId = TenantContext.require();
        DocumentOcrCheckpoints.ForDocument ocrCheckpoints = checkpoints.forDocument(tenantId, documentId);
        List<ExtractedPage> pages;
        try {
            pages = extractor.extract(FileType.fromFilename(document.filename()), bytes, ocrCheckpoints);
        } catch (UnparsableDocumentException | EmptyDocumentException | TooManyScannedPagesException | IllegalArgumentException e) {
            throw new PermanentJobFailure(e.getMessage(), e);
        }
        int inserted = 0;
        for (ExtractedPage page : pages) {
            inserted += documents.insertPage(tenantId, documentId, page, document.createdBy());
        }
        privacy.screenDocument(documentId, pages.stream().map(ExtractedPage::text).toList());
        audit.recordAs(null, "DOCUMENT_INGESTED", "document", documentId, Map.of(
                "jobId", job.id().toString(), "pages", pages.size(), "pagesInserted", inserted,
                "ocrPages", pages.stream().filter(page -> page.textSource() == TextSource.OCR).count(),
                "ocrPagesReused", ocrCheckpoints.reused()));
        return Optional.empty();
    }
}
