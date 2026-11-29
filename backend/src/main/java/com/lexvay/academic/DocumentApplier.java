package com.lexvay.academic;

import com.lexvay.academic.SyncReport.Count;
import com.lexvay.document.DocumentService;
import com.lexvay.document.DuplicateDocumentException;
import com.lexvay.document.FileType;
import com.lexvay.program.Course;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

/**
 * Brings in the documents of an export through {@link DocumentService}, so each goes through the limits, the duplicate rule,
 * the audit entry and the ingest job of an upload. A file is used only after its SHA-256 equals the manifest's. A version
 * of a document is brought in once: the same version again is not read, a changed file under the same version is refused,
 * and a new version is a new document beside the old one (rule 5). Content the program already holds is not stored twice.
 */
@Component
class DocumentApplier {

    private record Target(UUID programId, UUID courseVersionId) {
    }

    private final DocumentService documents;
    private final long maxBytes;
    private final long maxTotalBytes;

    DocumentApplier(DocumentService documents, @Value("${spring.servlet.multipart.max-file-size:25MB}") DataSize maxFileSize,
                    AcademicProperties properties) {
        this.documents = documents;
        this.maxBytes = maxFileSize.toBytes();
        this.maxTotalBytes = properties.maxExportBytes().toBytes();
    }

    void apply(SyncRun run, ExportSession export) {
        long broughtIn = 0;
        for (ExportManifest.Document item : run.manifest().documents()) {
            Optional<Target> target = target(run, item);
            if (target.isEmpty()) {
                run.report().count(Count.OUT_OF_SCOPE);
                continue;
            }
            run.list(item.id());
            Optional<UUID> known = run.refs().document(item.id(), item.version());
            if (known.isPresent()) {
                if (!documents.find(known.get()).sha256().equals(item.sha256())) {
                    throw new ExportRejected("Version " + item.version() + " of the document " + ExportPaths.printable(item.id())
                            + " was brought in with other content; a revised file needs a new version number");
                }
                run.report().count(Count.DOCUMENTS_UNCHANGED);
            } else if (item.version() < run.refs().newestDocumentVersion(item.id())) {
                throw new ExportRejected("Version " + item.version() + " of the document " + ExportPaths.printable(item.id())
                        + " is older than a version already brought in");
            } else {
                broughtIn += store(run, export, item, target.get(), broughtIn);
            }
        }
    }

    /** Reads, checks and stores one file; the number of bytes it holds. {@code broughtIn} is what the export has brought in before it. */
    private long store(SyncRun run, ExportSession export, ExportManifest.Document item, Target target, long broughtIn) {
        byte[] bytes = export.read(item.relativePath(), maxBytes);
        if (broughtIn + bytes.length > maxTotalBytes) {
            throw new ExportRejected("The documents of this export are larger than " + maxTotalBytes + " bytes together; "
                    + "the file of " + ExportPaths.printable(item.id()) + " would go beyond it");
        }
        if (!DocumentService.sha256(bytes).equals(item.sha256())) {
            throw new ExportRejected("The file of the document " + ExportPaths.printable(item.id()) + " version " + item.version()
                    + " does not match the SHA-256 in the manifest");
        }
        List<String> segments = ExportPaths.segments(item.relativePath());
        String filename = segments.get(segments.size() - 1);
        UUID documentId;
        try {
            DocumentService.requireUsableFile(filename, bytes);
            documentId = documents.store(target.programId(), filename, bytes, item.type(), target.courseVersionId(),
                    FileType.detectExported(filename, bytes)).documentId();
            run.report().count(Count.DOCUMENTS_STORED);
        } catch (DuplicateDocumentException held) {
            documentId = held.existingDocumentId();
            run.report().count(Count.DOCUMENTS_ALREADY_HELD);
        } catch (IllegalArgumentException refused) {
            throw new ExportRejected("The document " + ExportPaths.printable(item.id()) + " cannot be brought in: " + refused.getMessage(), refused);
        }
        run.refs().add(RefKind.DOCUMENT, item.id(), item.version(), documentId);
        return bytes.length;
    }

    /** The program, and for a course document the course's newest version, the document belongs to; empty when it is out of scope. */
    private static Optional<Target> target(SyncRun run, ExportManifest.Document item) {
        String reference = "The document " + item.id();
        if (item.courseId() == null) {
            if (!run.source().inScope(item.programId())) {
                return Optional.empty();
            }
            return Optional.of(new Target(run.program(item.programId(), reference), null));
        }
        Optional<String> programOfCourse = run.programOfListedCourse(item.courseId());
        if (programOfCourse.isPresent() && !run.source().inScope(programOfCourse.get())) {
            return Optional.empty();
        }
        Course course = run.course(run.course(item.courseId(), reference));
        return Optional.of(new Target(course.programId(), course.versions().get(course.versions().size() - 1).id()));
    }
}
