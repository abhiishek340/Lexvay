package com.lexvay.assessment;

import com.lexvay.assessment.match.EvidenceMatcher;
import com.lexvay.audit.AuditService;
import com.lexvay.auth.CurrentUser;
import com.lexvay.common.ConflictException;
import com.lexvay.common.NotFoundException;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobType;
import com.lexvay.llm.LlmClient;
import com.lexvay.program.Program;
import com.lexvay.program.ProgramService;
import com.lexvay.rule.Jurisdiction;
import com.lexvay.rule.JurisdictionRepository;
import com.lexvay.rule.NotAssessedRequirement;
import com.lexvay.rule.RuleVersion;
import com.lexvay.rule.RuleVersionRepository;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssessmentService {

    public record StartResult(UUID assessmentId, UUID jobId) {
    }

    public record JurisdictionSummary(String jurisdiction, long total, long evidenceFound, long evidenceMissing, long ambiguous,
                                      long decided) {
    }

    public record AssessmentView(UUID id, UUID programId, AssessmentStatus status, java.time.OffsetDateTime startedAt,
                                 java.time.OffsetDateTime finishedAt, String llmModel, String promptVersion,
                                 LocalDate assessmentAsOf, List<JurisdictionSummary> jurisdictions,
                                 java.time.OffsetDateTime createdAt) {
    }

    /**
     * The current mappings, and beside them the requirements of the same rule versions that this assessment does not assess
     * (LAW-3), so Review can say what the determination will not cover.
     */
    public record MappingsView(UUID assessmentId, String jurisdiction, List<Mapping> mappings, List<NotAssessedRequirement> notAssessed) {
    }

    private final AssessmentRepository assessments;
    private final MappingRepository mappings;
    private final ProgramService programs;
    private final JurisdictionRepository jurisdictions;
    private final RuleVersionRepository ruleVersions;
    private final JobRepository jobs;
    private final LlmClient llm;
    private final AuditService audit;

    public AssessmentService(AssessmentRepository assessments, MappingRepository mappings, ProgramService programs,
                             JurisdictionRepository jurisdictions, RuleVersionRepository ruleVersions, JobRepository jobs,
                             LlmClient llm, AuditService audit) {
        this.assessments = assessments;
        this.mappings = mappings;
        this.programs = programs;
        this.jurisdictions = jurisdictions;
        this.ruleVersions = ruleVersions;
        this.jobs = jobs;
        this.llm = llm;
        this.audit = audit;
    }

    /**
     * Refuses to start unless every target jurisdiction has a rule in force on {@code asOf} (today when null): an approved
     * version that is in force, or final and already effective, and not ended. It never falls back to the newest
     * version (D-050, D-556).
     */
    @Transactional
    public StartResult start(UUID programId, LocalDate asOf) {
        Program program = programs.get(programId);
        if (program.withdrawn() != null) {
            throw new ConflictException("Withdrawn by export " + program.withdrawn().exportId() + " on "
                    + program.withdrawn().at().withOffsetSameInstant(ZoneOffset.UTC).toLocalDate());
        }
        if (program.jurisdictions().isEmpty()) {
            throw new ConflictException("The program has no target jurisdictions");
        }
        LocalDate assessmentAsOf = asOf == null ? LocalDate.now(ZoneOffset.UTC) : asOf;
        List<Jurisdiction> targets = jurisdictions.findByCodes(program.jurisdictions());
        Map<UUID, RuleVersion> inForce = ruleVersions.findInForce(targets.stream().map(Jurisdiction::id).toList(),
                program.licenseType(), assessmentAsOf);
        List<String> missing = targets.stream().filter(j -> !inForce.containsKey(j.id())).map(Jurisdiction::code).toList();
        if (!missing.isEmpty()) {
            throw new ConflictException("No rule in force on " + assessmentAsOf + " for license type '" + program.licenseType()
                    + "' in: " + String.join(", ", missing) + ". Approve a requirement list with its legal status and dates first");
        }
        UUID id = UUID.randomUUID();
        UUID actor = CurrentUser.require().id();
        assessments.insert(id, TenantContext.require(), programId, llm.modelId(), EvidenceMatcher.PROMPT_VERSION, assessmentAsOf, actor);
        audit.record("ASSESSMENT_STARTED", "assessment", id, Map.of(
                "programId", programId.toString(), "jurisdictions", program.jurisdictions(), "llmModel", llm.modelId(),
                "promptVersion", EvidenceMatcher.PROMPT_VERSION, "assessmentAsOf", assessmentAsOf.toString()));
        UUID jobId = jobs.enqueue(JobType.RUN_ASSESSMENT, id, Map.of("assessmentId", id.toString()));
        return new StartResult(id, jobId);
    }

    @Transactional(readOnly = true)
    public Assessment require(UUID id) {
        return assessments.findById(id).orElseThrow(() -> new NotFoundException("Assessment not found"));
    }

    @Transactional(readOnly = true)
    public AssessmentView view(UUID id) {
        return view(require(id));
    }

    /** Newest first. The program must exist in the caller's tenant. */
    @Transactional(readOnly = true)
    public List<Assessment> listForProgram(UUID programId) {
        programs.get(programId);
        return assessments.findByProgram(programId);
    }

    /** The assessment the program screens show: the latest FINISHED one, with its per-jurisdiction counts. */
    @Transactional(readOnly = true)
    public Optional<AssessmentView> latestFinishedView(UUID programId) {
        return assessments.latestFinished(programId).map(this::view);
    }

    private AssessmentView view(Assessment a) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        for (Map<String, Object> row : assessments.findingCounts(a.id())) {
            long[] c = counts.computeIfAbsent((String) row.get("jurisdiction"), k -> new long[4]);
            long n = ((Number) row.get("n")).longValue();
            switch (Finding.valueOf((String) row.get("finding"))) {
                case EVIDENCE_FOUND -> c[0] += n;
                case EVIDENCE_MISSING -> c[1] += n;
                case AMBIGUOUS -> c[2] += n;
            }
            c[3] += ((Number) row.get("decided")).longValue();
        }
        List<JurisdictionSummary> summaries = counts.entrySet().stream()
                .map(e -> new JurisdictionSummary(e.getKey(), e.getValue()[0] + e.getValue()[1] + e.getValue()[2],
                        e.getValue()[0], e.getValue()[1], e.getValue()[2], e.getValue()[3]))
                .toList();
        return new AssessmentView(a.id(), a.programId(), a.status(), a.startedAt(), a.finishedAt(), a.llmModel(),
                a.promptVersion(), a.assessmentAsOf(), summaries, a.createdAt());
    }

    @Transactional(readOnly = true)
    public MappingsView mappings(UUID assessmentId, String jurisdiction) {
        require(assessmentId);
        boolean all = jurisdiction == null || jurisdiction.isBlank();
        List<Mapping> current = all ? mappings.findByAssessment(assessmentId) : mappings.findByAssessmentAndJurisdiction(assessmentId, jurisdiction);
        Map<UUID, String> jurisdictionByRuleVersion = new LinkedHashMap<>();
        current.forEach(m -> jurisdictionByRuleVersion.putIfAbsent(m.ruleVersionId(), m.jurisdiction()));
        return new MappingsView(assessmentId, all ? null : jurisdiction, current, ruleVersions.notAssessed(jurisdictionByRuleVersion));
    }
}
