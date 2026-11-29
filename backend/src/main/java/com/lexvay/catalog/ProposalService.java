package com.lexvay.catalog;

import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.document.Document;
import com.lexvay.document.DocumentRepository;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import com.lexvay.privacy.PrivacyRepository;
import com.lexvay.program.ProgramService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proposed academic facts (AC-3). A catalog document is read by a job; each proposal waits for a person, and only an
 * acceptance changes the program (product rule 1). Every action is audited (rule 9).
 */
@Service
public class ProposalService {

    private final ProposalRepository proposals;
    private final ProposalApplier applier;
    private final CatalogProfiles profiles;
    private final ProgramService programs;
    private final DocumentRepository documents;
    private final JobRepository jobs;
    private final AuditService audit;
    private final PrivacyRepository privacy;

    ProposalService(ProposalRepository proposals, ProposalApplier applier, CatalogProfiles profiles, ProgramService programs,
                    DocumentRepository documents, JobRepository jobs, AuditService audit, PrivacyRepository privacy) {
        this.proposals = proposals;
        this.applier = applier;
        this.profiles = profiles;
        this.programs = programs;
        this.documents = documents;
        this.jobs = jobs;
        this.audit = audit;
        this.privacy = privacy;
    }

    /** Queues the reading of a document of the program; the id of the job. The result is audited when the job has run. */
    @Transactional
    public UUID requestReading(UUID programId, UUID documentId) {
        programs.get(programId);
        Document document = documents.findById(documentId).filter(d -> programId.equals(d.programId()))
                .orElseThrow(() -> new NotFoundException("Document not found in this program"));
        profiles.select(document);
        if (privacy.held(documentId)) {
            throw new ConflictException("The document is held for privacy review; an administrator decides before it is read");
        }
        if (documents.page(documentId, 1).isEmpty()) {
            throw new ConflictException("The document has not been read yet; ask again when its text is ready");
        }
        return jobs.enqueue(JobType.PROPOSE_ACADEMIC_FACTS, documentId, Map.of("documentId", documentId.toString(),
                "programId", programId.toString(), "requestedBy", CurrentUser.require().id().toString()));
    }

    @Transactional(readOnly = true)
    public List<Proposal> list(UUID programId) {
        programs.get(programId);
        return proposals.findByProgram(programId);
    }

    /**
     * Records a person's decision. An acceptance applies the fact in this transaction through the existing services, or refuses
     * with 409 and changes nothing when it conflicts with what the program already records. A proposal is decided once.
     */
    @Transactional
    public Proposal decide(UUID proposalId, DecisionRequest request) {
        Proposal proposal = proposals.findById(proposalId).orElseThrow(() -> new NotFoundException("Proposal not found"));
        if (proposal.decision() != null) {
            throw new ConflictException("This proposal was already decided");
        }
        boolean accepted = request.decision() == Proposal.Outcome.ACCEPTED;
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
        if (!accepted && reason == null) {
            throw new IllegalArgumentException("A reason is required to reject a proposal");
        }
        List<Proposal.Applied> applied = accepted ? applier.apply(proposal, request.creditUnit()) : List.of();
        UUID tenantId = TenantContext.require();
        try {
            proposals.insertDecision(tenantId, proposalId, request.decision(), reason, CurrentUser.require().id());
        } catch (DuplicateKeyException decidedMeanwhile) {
            throw new ConflictException("This proposal was already decided");
        }
        proposals.insertApplied(tenantId, proposalId, applied);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("programId", proposal.programId().toString());
        detail.put("documentId", proposal.documentId().toString());
        detail.put("kind", proposal.kind().name());
        detail.put("decision", request.decision().name());
        if (reason != null) {
            detail.put("reason", reason);
        }
        detail.put("applied", applied.stream().map(a -> Map.of("kind", a.kind().name(), "id", a.id().toString(), "effect", a.effect().name())).toList());
        audit.record("ACADEMIC_PROPOSAL_DECIDED", "academic_proposal", proposalId, detail);
        return proposals.findById(proposalId).orElseThrow();
    }
}
