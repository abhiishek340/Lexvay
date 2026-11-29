package com.lexvay.privacy;

import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.auth.Role;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Student-data screening and quarantine (PRIV-1, product rule 8). The people decide: the screen only holds a document,
 * and an administrator confirms it clean or withdraws it. Every step is an appended event and an audit entry that names
 * rule codes, never the text that matched.
 */
@Service
public class PrivacyService {

    private final PrivacyScreen screen;
    private final PrivacyRepository repository;
    private final DocumentRepository documents;
    private final AuditService audit;

    public PrivacyService(PrivacyScreen screen, PrivacyRepository repository, DocumentRepository documents, AuditService audit) {
        this.screen = screen;
        this.repository = repository;
        this.documents = documents;
        this.audit = audit;
    }

    /**
     * Screens the text of a document that was just read and holds it when a rule fires. Runs in the ingest transaction,
     * after the pages are stored and before the transaction commits, so no reader sees the pages of a flagged document
     * as released. A document that already has a privacy event is not screened again: a retried job changes nothing, and an
     * administrator's decision stands.
     *
     * @return the rules that fired; empty when the document passed or was decided already
     */
    public Set<ScreenCode> screenDocument(UUID documentId, List<String> pageTexts) {
        if (repository.state(documentId).isPresent()) {
            return Set.of();
        }
        Set<ScreenCode> fired = screen.screen(pageTexts, repository.settings());
        if (!fired.isEmpty()) {
            List<String> reasons = fired.stream().map(Enum::name).toList();
            repository.insertEvent(TenantContext.require(), documentId, PrivacyEventKind.SCREEN_FLAGGED, reasons, null);
            audit.recordAs(null, "DOCUMENT_PRIVACY_FLAGGED", "document", documentId, Map.of("reasons", reasons));
        }
        return fired;
    }

    /**
     * Refuses a review note or an evidence comment that looks like student data, with the rule codes and not the text.
     *
     * @throws IllegalArgumentException (HTTP 400) when a rule fires
     */
    public void requireNoStudentData(String text, String field) {
        if (text == null || text.isBlank()) {
            return;
        }
        Set<ScreenCode> fired = screen.screen(List.of(text), repository.settings());
        if (!fired.isEmpty()) {
            throw new IllegalArgumentException("The " + field + " looks like it holds student data (" + String.join(", ",
                    fired.stream().map(Enum::name).toList()) + "). Remove it and describe the document or the requirement instead.");
        }
    }

    /**
     * Whether the signed-in person may read the text or the file of a document: a held one only an administrator reads, who
     * is the person that must decide what to do with it.
     */
    public static boolean readable(boolean held) {
        return !held || CurrentUser.require().role() == Role.ADMIN;
    }

    /** @throws NotFoundException when the document is held and the signed-in person is not an administrator */
    public void requireReadable(UUID documentId) {
        if (!readable(repository.held(documentId))) {
            throw new NotFoundException("Document not found");
        }
    }

    /** Records that the person who uploaded the document attested it is a curriculum document. */
    public void attest(UUID documentId) {
        repository.insertAttestation(TenantContext.require(), documentId, CurrentUser.require().id());
    }

    @Transactional
    public PrivacyState confirmClean(UUID documentId) {
        PrivacyState decided = decide(documentId, PrivacyEventKind.CONFIRMED_CLEAN);
        audit.record("DOCUMENT_PRIVACY_CONFIRMED_CLEAN", "document", documentId, Map.of("reasons", decided.reasons()));
        return decided;
    }

    @Transactional
    public PrivacyState withdraw(UUID documentId) {
        PrivacyState decided = decide(documentId, PrivacyEventKind.WITHDRAWN);
        audit.record("DOCUMENT_PRIVACY_WITHDRAWN", "document", documentId, Map.of("reasons", decided.reasons()));
        return decided;
    }

    /** Appends the administrator's decision on a document the screen holds; the rules that held it stay on the new event. */
    private PrivacyState decide(UUID documentId, PrivacyEventKind kind) {
        documents.findById(documentId).orElseThrow(() -> new NotFoundException("Document not found"));
        PrivacyState current = repository.state(documentId).orElse(null);
        if (current == null || current.kind() != PrivacyEventKind.SCREEN_FLAGGED) {
            throw new ConflictException("Only a document the screen holds can be confirmed or withdrawn");
        }
        repository.insertEvent(TenantContext.require(), documentId, kind, current.reasons(), CurrentUser.require().id());
        return new PrivacyState(kind, current.reasons());
    }

    @Transactional(readOnly = true)
    public PrivacySettings settings() {
        return repository.settings();
    }

    @Transactional
    public PrivacySettings changeSettings(List<String> studentIdMasks, List<String> staffEmailDomains) {
        PrivacySettings before = repository.settings();
        PrivacySettings settings = PrivacySettings.validated(studentIdMasks, staffEmailDomains);
        repository.insertSettings(TenantContext.require(), settings, CurrentUser.require().id());
        audit.record("PRIVACY_SETTINGS_CHANGED", "tenant", TenantContext.require(), Map.of(
                "studentIdMasksBefore", before.studentIdMasks(), "studentIdMasksAfter", settings.studentIdMasks(),
                "staffEmailDomainsBefore", before.staffEmailDomains(), "staffEmailDomainsAfter", settings.staffEmailDomains()));
        return settings;
    }
}
