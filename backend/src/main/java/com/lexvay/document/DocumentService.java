package com.lexvay.document;

import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import com.lexvay.privacy.PrivacyService;
import com.lexvay.privacy.PrivacyState;
import com.lexvay.program.CourseRepository;
import com.lexvay.program.ProgramService;
import com.lexvay.program.Origin;
import com.lexvay.program.Withdrawal;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.apache.pdfbox.io.RandomAccessStreamCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentService {

    static final int MAX_FILENAME_LENGTH = 255;

    public record UploadResult(UUID documentId, UUID jobId) {
    }

    public record PageSummary(int pageNumber, int charStart, int charEnd, int length, TextSource textSource,
                              Double ocrConfidence) {
    }

    /** A single page of extracted text with where it belongs. Pages never change once ingested. */
    public record PageView(UUID documentId, String filename, DocumentKind kind, String courseCode, Boolean courseRequired,
                           int pageNumber, int pageCount, String text, TextSource textSource, Double ocrConfidence) {
    }

    public record IngestStatus(UUID jobId, String status, String error) {
    }

    /**
     * A program document with its course context, for choosing a passage (F4). {@code current}: a program-level
     * document, or one of a course version no other version supersedes. {@code pageCount} 0: no text yet.
     * {@code withdrawn}: an academic export withdrew the document (AC-2b); its pages stay and no new assessment reads them.
     * {@code privacy}: the document's newest privacy event (PRIV-1), or null when it never had one; a held document is out
     * of search, prompts and packages.
     */
    public record ProgramDocumentView(UUID id, String filename, DocumentKind kind, UUID courseVersionId, String courseCode,
                                      String courseTitle, String catalogYear, Boolean courseRequired, int pageCount,
                                      boolean current, java.time.OffsetDateTime createdAt, Withdrawal withdrawn,
                                      Origin origin, PrivacyState privacy) {
    }

    public record DocumentView(UUID id, UUID programId, UUID courseVersionId, String filename, String sha256,
                               DocumentKind kind, java.time.OffsetDateTime createdAt, UUID createdBy,
                               List<PageSummary> pages, IngestStatus ingest, Withdrawal withdrawn,
                               Origin origin, PrivacyState privacy) {
    }

    private final DocumentRepository documents;
    private final ProgramService programs;
    private final CourseRepository courses;
    private final FileStore files;
    private final JobRepository jobs;
    private final AuditService audit;
    private final DataSize pdfMaxMemory;
    private final RandomAccessStreamCache.StreamCacheCreateFunction pdfStreamCache;
    private final PrivacyService privacy;

    public DocumentService(DocumentRepository documents, ProgramService programs, CourseRepository courses,
                           FileStore files, JobRepository jobs, AuditService audit, PrivacyService privacy,
                           @Value("${lexvay.pdf.max-memory:256MB}") DataSize pdfMaxMemory) {
        this.documents = documents;
        this.programs = programs;
        this.courses = courses;
        this.files = files;
        this.jobs = jobs;
        this.audit = audit;
        this.pdfMaxMemory = pdfMaxMemory;
        this.pdfStreamCache = ContentLimits.pdfStreamCache(pdfMaxMemory);
        this.privacy = privacy;
    }

    /** @param attested the uploader's statement that the file is a curriculum document and holds no student data (PRIV-1) */
    @Transactional
    public UploadResult upload(UUID programId, MultipartFile file, DocumentKind kind, UUID courseVersionId, boolean attested) {
        programs.get(programId);
        if (!attested) {
            throw new IllegalArgumentException("Confirm that the file is a curriculum document: student work, evaluations, hour logs and rosters do not belong here");
        }
        if (kind == DocumentKind.RULE_TEXT) {
            throw new IllegalArgumentException("Rule text is entered through rule versions, not uploaded to a program");
        }
        byte[] bytes = read(file);
        String filename = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        requireUsableFile(filename, bytes);
        UploadResult stored = store(programId, filename, bytes, kind, courseVersionId, FileType.detect(filename, bytes));
        privacy.attest(stored.documentId());
        return stored;
    }

    /**
     * Stores a program document that arrived by a way other than a person's upload, such as an academic export: the same
     * limits, the same duplicate rule (the same content in a program is a {@link DuplicateDocumentException} carrying the
     * existing document), the same audit entry and the same ingest job. It runs in the caller's transaction and is not
     * itself transactional, so a caller that handles the duplicate does not find the transaction marked for rollback.
     * The actor is the signed-in user, or the system (no user) for a job.
     */
    public UploadResult store(UUID programId, String filename, byte[] bytes, DocumentKind kind, UUID courseVersionId, FileType type) {
        if (type == FileType.DOCX) {
            ContentLimits.requireSafeDocx(bytes);
        } else if (type == FileType.PDF) {
            ContentLimits.requireBoundedPdfStreams(bytes, pdfMaxMemory);
            ContentLimits.requirePdfPages(bytes, pdfStreamCache);
        }
        if (courseVersionId != null) {
            var version = courses.findVersion(courseVersionId)
                    .orElseThrow(() -> new IllegalArgumentException("Course version not found"));
            if (!version.programId().equals(programId)) {
                throw new IllegalArgumentException("Course version belongs to a different program");
            }
        }
        String sha256 = sha256(bytes);
        documents.findDuplicate(programId, sha256).ifPresent(existing -> {
            throw new DuplicateDocumentException(existing.id());
        });

        UUID tenantId = TenantContext.require();
        UUID actor = CurrentUser.idOrNull();
        UUID documentId = UUID.randomUUID();
        String storageKey = tenantId + "/" + documentId;
        files.put(storageKey, bytes);
        try {
            documents.insert(documentId, tenantId, programId, courseVersionId, filename, sha256, storageKey, kind, actor);
        } catch (DuplicateKeyException race) {
            throw new DuplicateDocumentException(documents.findDuplicate(programId, sha256).map(Document::id).orElseThrow());
        }
        audit.record("DOCUMENT_UPLOADED", "document", documentId, Map.of(
                "filename", filename, "kind", kind.name(), "sha256", sha256, "bytes", bytes.length,
                "programId", programId.toString()));
        UUID jobId = jobs.enqueue(JobType.INGEST_DOCUMENT, documentId, Map.of("documentId", documentId.toString()));
        return new UploadResult(documentId, jobId);
    }

    /**
     * Stores rule text, which belongs to no program (D-009): the file, the document row and its already extracted
     * pages (D-044), so a rule version can be extracted at once without an ingest job. The caller is a person or,
     * for a rule source check, the system (no user). Content already stored for this tenant is a
     * {@link DuplicateDocumentException} carrying the existing document. It runs in the caller's transaction and is not
     * itself transactional, so a caller that handles the duplicate does not find the transaction marked for rollback.
     */
    public UUID storeRuleText(byte[] bytes, String filename, List<ExtractedPage> pages) {
        String sha256 = sha256(bytes);
        documents.findDuplicate(null, sha256).ifPresent(existing -> {
            throw new DuplicateDocumentException(existing.id());
        });
        UUID tenantId = TenantContext.require();
        UUID actor = CurrentUser.idOrNull();
        UUID documentId = UUID.randomUUID();
        String storageKey = tenantId + "/" + documentId;
        files.put(storageKey, bytes);
        documents.insert(documentId, tenantId, null, null, filename, sha256, storageKey, DocumentKind.RULE_TEXT, actor);
        for (ExtractedPage page : pages) {
            documents.insertPage(tenantId, documentId, page, actor);
        }
        return documentId;
    }

    @Transactional(readOnly = true)
    public DocumentView get(UUID id) {
        Document document = find(id);
        List<PageSummary> pages = documents.pages(id).stream()
                .map(p -> new PageSummary(p.pageNumber(), p.charStart(), p.charEnd(), p.text().length(), p.textSource(),
                        p.ocrConfidence()))
                .toList();
        Optional<IngestStatus> ingest = jobs.latest(JobType.INGEST_DOCUMENT, id)
                .map(j -> new IngestStatus(j.id(), j.status().name(), j.error()));
        DocumentRepository.Provenance provenance = documents.provenance(id);
        return new DocumentView(document.id(), document.programId(), document.courseVersionId(), document.filename(),
                document.sha256(), document.kind(), document.createdAt(), document.createdBy(), pages, ingest.orElse(null),
                provenance.withdrawn(), provenance.origin(), provenance.privacy());
    }

    /** Every document of the program, program-level documents first, then by course and newest catalog year. */
    @Transactional(readOnly = true)
    public List<ProgramDocumentView> forProgram(UUID programId) {
        programs.get(programId);
        return documents.viewsByProgram(programId);
    }

    /** The document row, one statement; row-level security makes another tenant's document not found. */
    @Transactional(readOnly = true)
    public Document find(UUID id) {
        return documents.findById(id).orElseThrow(() -> new NotFoundException("Document not found"));
    }

    /** {@link #find}, for a reader of the document's file: a document the privacy screen holds is not found by anyone but an administrator. */
    @Transactional(readOnly = true)
    public Document findReadable(UUID id) {
        Document document = find(id);
        privacy.requireReadable(id);
        return document;
    }

    /** The original uploaded bytes from the file store; no database work, so it runs outside any transaction. */
    public byte[] content(Document document) {
        return files.get(document.storageKey());
    }

    @Transactional(readOnly = true)
    public DocumentRepository.PageWithContext page(UUID id, int pageNumber) {
        DocumentRepository.PageWithContext page = documents.pageWithContext(id, pageNumber)
                .orElseThrow(() -> new NotFoundException("Document page not found"));
        if (!PrivacyService.readable(page.held())) {
            throw new NotFoundException("Document page not found");
        }
        return page;
    }

    /** A file that is not empty and whose name can be stored; the checks that come before its type is detected. */
    public static void requireUsableFile(String filename, byte[] bytes) {
        if (bytes.length == 0) {
            throw new IllegalArgumentException("File is empty");
        }
        if (filename.length() > MAX_FILENAME_LENGTH || filename.chars().anyMatch(DocumentService::isHiddenInName)) {
            throw new IllegalArgumentException("File name must be at most " + MAX_FILENAME_LENGTH
                    + " characters and contain no control characters");
        }
    }

    /**
     * A control character, or a character that reorders the text around it (the bidirectional marks, embeddings, overrides
     * and isolates): with one, {@code report-fdp.exe} can be shown as {@code report-exe.pdf} wherever the name is listed (SEC-4).
     */
    private static boolean isHiddenInName(int character) {
        return Character.isISOControl(character) || character == 0x061C || character == 0x200E || character == 0x200F
                || (character >= 0x202A && character <= 0x202E) || (character >= 0x2066 && character <= 0x2069);
    }

    public static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }

    /** A fresh SHA-256 digest, for content that is hashed as it streams past. */
    public static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] read(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read upload", e);
        }
    }
}
