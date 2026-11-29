package com.lexvay.catalog;

import com.lexvay.audit.AuditService;
import com.lexvay.common.TenantContext;
import com.lexvay.document.Document;
import com.lexvay.document.DocumentPage;
import com.lexvay.document.DocumentRepository;
import com.lexvay.privacy.PrivacyRepository;
import com.lexvay.job.Job;
import com.lexvay.job.JobHandler;
import com.lexvay.job.JobResult;
import com.lexvay.job.JobType;
import com.lexvay.job.PermanentJobFailure;
import com.lexvay.job.ProposeFactsResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Reads a stored catalog document with the profile that handles it and stores what it states as proposals (AC-3). Nothing is
 * applied. A candidate whose quote is not found in the stored page is dropped and counted (rule 2). The job is idempotent: a
 * page already read by the same profile adds nothing. The audit entry names the person who asked, and the counts; the job's result carries the same counts for the screen (JOB-1).
 */
@Component
public class ProposeFactsHandler implements JobHandler {

    private final DocumentRepository documents;
    private final CatalogProfiles profiles;
    private final ProposalRepository proposals;
    private final AuditService audit;
    private final PrivacyRepository privacy;

    ProposeFactsHandler(DocumentRepository documents, CatalogProfiles profiles, ProposalRepository proposals, AuditService audit,
                        PrivacyRepository privacy) {
        this.documents = documents;
        this.profiles = profiles;
        this.proposals = proposals;
        this.audit = audit;
        this.privacy = privacy;
    }

    @Override
    public JobType type() {
        return JobType.PROPOSE_ACADEMIC_FACTS;
    }

    @Override
    public Optional<JobResult> handle(Job job, Map<String, Object> payload) {
        UUID documentId = UUID.fromString(String.valueOf(payload.get("documentId")));
        UUID requestedBy = UUID.fromString(String.valueOf(payload.get("requestedBy")));
        Document document = documents.findById(documentId).orElseThrow(() -> new PermanentJobFailure("Document " + documentId + " not found"));
        if (privacy.held(documentId)) {
            throw new PermanentJobFailure("Document " + documentId + " is held for privacy review");
        }
        CatalogProfile profile;
        try {
            profile = profiles.select(document);
        } catch (IllegalArgumentException e) {
            throw new PermanentJobFailure(e.getMessage(), e);
        }
        List<DocumentPage> pages = documents.pages(documentId);
        ProposalVerifier.Result result = ProposalVerifier.verify(profile.profile(pages), pages);
        UUID tenantId = TenantContext.require();
        int stored = result.verified().stream()
                .mapToInt(fact -> proposals.insert(tenantId, document.programId(), documentId, fact, profile.name(), requestedBy)).sum();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("jobId", job.id().toString());
        detail.put("programId", document.programId().toString());
        detail.put("parserVersion", profile.name());
        detail.put("proposed", stored);
        detail.put("dropped", result.dropped());
        audit.recordAs(requestedBy, "ACADEMIC_FACTS_PROPOSED", "document", documentId, detail);
        return Optional.of(new ProposeFactsResult(stored, result.dropped()));
    }
}
