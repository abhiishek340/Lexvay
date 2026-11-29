package com.lexvay.eval;

import com.lexvay.academic.AcademicProperties;
import com.lexvay.academic.AcademicSourceService;
import com.lexvay.assessment.Assessment;
import com.lexvay.assessment.AssessmentService;
import com.lexvay.assessment.AssessmentStatus;
import com.lexvay.assessment.Finding;
import com.lexvay.assessment.Mapping;
import com.lexvay.auth.LexvayUser;
import com.lexvay.auth.Role;
import com.lexvay.catalog.DecisionRequest;
import com.lexvay.catalog.Proposal;
import com.lexvay.catalog.ProposalService;
import com.lexvay.change.ChangeEventView;
import com.lexvay.change.ChangeKind;
import com.lexvay.change.ChangeService;
import com.lexvay.change.ChangeStatus;
import com.lexvay.common.ConflictException;
import com.lexvay.document.DocumentKind;
import com.lexvay.document.DocumentService;
import com.lexvay.document.FileType;
import com.lexvay.job.JobRunner;
import com.lexvay.llm.FakeLlmClient;
import com.lexvay.llm.LlmClient;
import com.lexvay.program.Program;
import com.lexvay.program.ProgramService;
import com.lexvay.review.ReviewKind;
import com.lexvay.review.ReviewRequest;
import com.lexvay.review.ReviewService;
import com.lexvay.rule.CreateRuleVersionRequest;
import com.lexvay.rule.RuleVersionService;
import com.lexvay.seed.SeedLoader;
import com.lexvay.seed.SeedManifest;
import com.lexvay.tenant.AppUserRepository;
import com.lexvay.tenant.DataMode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Builds the situations of a scenario key (EV-3, D-702) in a tenant the seed has just loaded. Everything a scenario does goes
 * through the services a person's action or an institution's export goes through, as the seeded user of the role that acts
 * (audit, versioning, the legal-status rules and the withdrawal rules all apply); nothing here writes a table. A scenario
 * brings the seeded curriculum in as a second program by an academic export ({@link ScenarioExport}) because only an export
 * can withdraw anything, then runs its steps in order. What a service refuses is not an error of the lab but a fact of the
 * scenario: it is recorded as a note, and the answers that follow are whatever the system then gives (or, when no assessment
 * could be made, nothing).
 */
@Service
class ScenarioBuilder {

    /** What a proposal says of itself; it also makes the text another document than the seeded rule's, which a tenant stores once. */
    private static final String PROPOSAL_NOTICE = "\nThis text is a proposal of the (fictional) board. It has not been adopted and is not in force.\n";

    /** What an agency's form of a proposal says of the day it expects (LAW-1): the day, and that it is not the effective date. */
    private static String anticipatedNotice(LocalDate day) {
        return "\nThis rule change MAY become effective on: " + day.format(DateTimeFormatter.ofPattern("MM/dd/uuuu")) + "\n"
                + "NOTE: The date above is the day the (fictional) board expects. It is NOT the effective date.\n";
    }

    /** What a scenario left: the assessment its answers are read from, null when it was refused or never asked for. */
    record Built(UUID programId, UUID assessmentId, List<String> notes) {
    }

    private final AcademicSourceService sources;
    private final AcademicProperties properties;
    private final ProgramService programs;
    private final DocumentService documents;
    private final AssessmentService assessments;
    private final ReviewService reviews;
    private final RuleVersionService ruleVersions;
    private final ChangeService changes;
    private final ProposalService proposals;
    private final SeedLoader seeds;
    private final AppUserRepository users;
    private final JobRunner jobs;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final Clock clock;
    private final LlmClient llm;

    ScenarioBuilder(AcademicSourceService sources, AcademicProperties properties, ProgramService programs, DocumentService documents,
                    AssessmentService assessments, ReviewService reviews, RuleVersionService ruleVersions, ChangeService changes,
                    ProposalService proposals, SeedLoader seeds, AppUserRepository users, JobRunner jobs, TransactionTemplate transaction, ObjectMapper json,
                    Clock clock, LlmClient llm) {
        this.sources = sources;
        this.properties = properties;
        this.programs = programs;
        this.documents = documents;
        this.assessments = assessments;
        this.reviews = reviews;
        this.ruleVersions = ruleVersions;
        this.changes = changes;
        this.proposals = proposals;
        this.seeds = seeds;
        this.users = users;
        this.jobs = jobs;
        this.transaction = transaction;
        this.json = json;
        this.clock = clock;
        this.llm = llm;
    }

    /**
     * @param assessed the tenant the seed has loaded, current while this runs
     * @param seed     the seed's demo tenant as the manifest declares it, with the change-tracking demo the isolated copy leaves out
     */
    Built build(EvalService.Assessed assessed, SeedManifest.Tenant seed, Path seedDir, ScenarioFixtures fixtures, AnswerKey.Scenario scenario) {
        if (!properties.hasDropRoot()) {
            throw new IllegalStateException("BLOCKED: scenario " + scenario.id() + " needs an academic drop root, and none is configured "
                    + "(LEXVAY_ACADEMIC_DROP_ROOT; scripts/eval.sh sets one)");
        }
        return new Run(assessed, seed, seedDir, fixtures, scenario).execute();
    }

    private final class Run {

        private final EvalService.Assessed assessed;
        private final SeedManifest.Tenant seed;
        private final Path seedDir;
        private final ScenarioFixtures fixtures;
        private final AnswerKey.Scenario scenario;
        private final Map<Role, LexvayUser> actors = new EnumMap<>(Role.class);
        private final List<String> notes = new ArrayList<>();
        private ScenarioExport export;
        private UUID programId;
        private UUID assessmentId;
        private UUID changeEventId;
        private UUID proposedRuleId;

        Run(EvalService.Assessed assessed, SeedManifest.Tenant seed, Path seedDir, ScenarioFixtures fixtures, AnswerKey.Scenario scenario) {
            this.assessed = assessed;
            this.seed = seed;
            this.seedDir = seedDir;
            this.fixtures = fixtures;
            this.scenario = scenario;
        }

        Built execute() {
            assessed.spec().users().forEach(u -> actors.put(Role.valueOf(u.role()), users.findForLogin(u.email())
                    .orElseThrow(() -> new IllegalStateException("The seeded user " + u.email() + " is not in the tenant"))));
            requireNamed();
            try {
                export = as(Role.ADMIN, () -> new ScenarioExport(sources, jobs, json, Path.of(properties.dropRoot()), clock.instant()));
                bringIn();
                for (AnswerKey.Step step : scenario.steps()) {
                    apply(step);
                }
                return new Built(programId, assessmentId, List.copyOf(notes));
            } finally {
                if (export != null) {
                    export.close();
                }
            }
        }

        /** A scenario that names a course or a file the seed does not hold would withdraw nothing and say nothing: refuse it. */
        private void requireNamed() {
            Set<String> codes = seed.courses().stream().map(SeedManifest.Course::code).collect(Collectors.toSet());
            Set<String> files = new HashSet<>(seed.documents().stream().map(SeedManifest.Document::file).toList());
            seed.courses().stream().map(SeedManifest.Course::syllabus).filter(Objects::nonNull).forEach(files::add);
            for (AnswerKey.Step step : scenario.steps()) {
                step.courses().stream().filter(code -> !codes.contains(code)).findFirst().ifPresent(code -> {
                    throw new IllegalStateException("Scenario " + scenario.id() + " withdraws the course " + code + ", which the seed does not hold");
                });
                step.documents().stream().filter(file -> !files.contains(file)).findFirst().ifPresent(file -> {
                    throw new IllegalStateException("Scenario " + scenario.id() + " withdraws the document " + file + ", which the seed does not hold");
                });
            }
        }

        /** The seeded curriculum comes in by an export, as a program of the scenario's license type with the scenario's target states. */
        private void bringIn() {
            String licenseType = scenario.licenseType() == null ? seed.program().licenseType() : scenario.licenseType();
            String name = seed.program().name() + " (scenario " + scenario.id() + ")";
            export.bringIn(seed, seedDir, name, licenseType);
            as(Role.ADMIN, export::sync);
            programId = programs.list().stream().filter(p -> p.name().equals(name)).findFirst().map(Program::id)
                    .orElseThrow(() -> new IllegalStateException("The export did not bring in the program " + name));
            for (String state : scenario.states()) {
                as(Role.ADMIN, () -> programs.addJurisdiction(programId, state));
            }
            Map<String, UUID> documentByFile = new HashMap<>();
            documents.forProgram(programId).forEach(d -> documentByFile.put(d.filename(), d.id()));
            assessed.model().beforeMatching(documentByFile);
        }

        private void apply(AnswerKey.Step step) {
            switch (step.step()) {
                case withdraw -> withdraw(step);
                case newVersion -> newVersion(step);
                case assess -> assess(step);
                case accept -> accept(step);
                case supersede -> supersede(step);
                case rerun -> rerun();
                case catalog -> catalog(step);
                case proposeRule -> proposeRule(step);
                case approveRule -> approveRule();
                case upload -> upload(step);
                case modelSays -> modelSays(step);
            }
        }

        private void withdraw(AnswerKey.Step step) {
            List<String> ids = new ArrayList<>(step.courses().stream().map(ScenarioExport::courseId).toList());
            step.documents().stream().map(ScenarioExport::documentId).forEach(ids::add);
            String exportId = export.withdraw(ids);
            as(Role.ADMIN, export::sync);
            notes.add("export " + exportId + " withdrew " + String.join(", ", step.courses()) + (step.courses().isEmpty() || step.documents().isEmpty() ? "" : ", ")
                    + String.join(", ", step.documents()));
        }

        private void newVersion(AnswerKey.Step step) {
            export.newVersion(seed, step.documents());
            as(Role.ADMIN, export::sync);
            notes.add("the institution gave a second version to " + String.join(", ", step.documents()));
        }

        private void assess(AnswerKey.Step step) {
            assessmentId = null;
            UUID started;
            try {
                started = as(Role.REVIEWER, () -> assessments.start(programId, step.asOf())).assessmentId();
            } catch (ConflictException refused) {
                notes.add("the assessment" + (step.asOf() == null ? "" : " as of " + step.asOf()) + " was refused: " + refused.getMessage());
                return;
            }
            jobs.runPending();
            Assessment finished = assessments.require(started);
            if (finished.status() != AssessmentStatus.FINISHED) {
                throw new IllegalStateException("The assessment of scenario " + scenario.id() + " ended as " + finished.status() + ", not FINISHED");
            }
            assessmentId = started;
        }

        private void accept(AnswerKey.Step step) {
            Mapping mapping = assessments.mappings(requireAssessment("accept"), step.state()).mappings().stream()
                    .filter(m -> m.requirement().ref().equals(step.ref())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Scenario " + scenario.id() + ": no finding for " + step.state() + "/" + step.ref()));
            as(Role.REVIEWER, () -> reviews.review(mapping.id(), new ReviewRequest(ReviewKind.ACCEPTED, null)));
            notes.add("a reviewer accepted " + step.state() + "/" + step.ref() + " (" + mapping.finding() + ")");
        }

        /** The seeded revision of the state's rules is added and approved, which opens a change event for what was assessed. */
        private void supersede(AnswerKey.Step step) {
            SeedManifest.ChangeRuleVersion revision = seed.changes().ruleVersion();
            if (revision == null || !revision.jurisdiction().equals(step.state())) {
                throw new IllegalStateException("Scenario " + scenario.id() + ": the seed holds no revision of the rules of " + step.state());
            }
            UUID created = seeds.supersedeRuleVersion(seed.program().licenseType(), revision, seedDir, assessed.model(),
                    actors.get(Role.CONTRIBUTOR), actors.get(Role.REVIEWER));
            changeEventId = changes.list().stream().filter(c -> c.kind() == ChangeKind.RULE_VERSION && c.newId().equals(created))
                    .map(ChangeEventView::id).findFirst()
                    .orElseThrow(() -> new IllegalStateException("The revision of " + step.state() + " opened no change event"));
        }

        private void rerun() {
            if (changeEventId == null) {
                throw new IllegalStateException("Scenario " + scenario.id() + ": a rerun step needs a supersede step before it");
            }
            as(Role.REVIEWER, () -> changes.rerun(changeEventId));
            jobs.runPending();
            ChangeStatus status = changes.list().stream().filter(c -> c.id().equals(changeEventId)).map(ChangeEventView::status).findFirst().orElseThrow();
            if (status != ChangeStatus.HANDLED) {
                throw new IllegalStateException("The re-run of scenario " + scenario.id() + " did not finish: the change is " + status);
            }
        }

        /** A catalog page is stored, read, and every proposal a person could accept is accepted: the fastest a catalog can enter. */
        private void catalog(AnswerKey.Step step) {
            byte[] bytes = step.text().getBytes(StandardCharsets.UTF_8);
            UUID documentId = as(Role.CONTRIBUTOR, () -> transaction.execute(status -> documents.store(programId, step.file(), bytes,
                    DocumentKind.DEGREE_PLAN, null, FileType.TXT))).documentId();
            jobs.runPending();
            as(Role.REVIEWER, () -> proposals.requestReading(programId, documentId));
            jobs.runPending();
            int accepted = 0;
            int refused = 0;
            List<Proposal> proposed = proposals.list(programId);
            for (Proposal proposal : proposed) {
                try {
                    as(Role.REVIEWER, () -> proposals.decide(proposal.id(), new DecisionRequest(Proposal.Outcome.ACCEPTED, null, null)));
                    accepted++;
                } catch (ConflictException conflict) {
                    refused++;
                }
            }
            notes.add("the catalog page " + step.file() + " gave " + proposed.size() + " proposals; " + accepted + " accepted, " + refused + " refused");
        }

        /** A rule version of the state with the given legal status, from the seed's own rule text, in the scenario's license type. */
        private void proposeRule(AnswerKey.Step step) {
            SeedManifest.RuleVersion seeded = seed.ruleVersions().stream().filter(v -> v.jurisdiction().equals(step.state())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Scenario " + scenario.id() + ": the seed holds no rules of " + step.state()));
            String text;
            try {
                text = Files.readString(seedDir.resolve("rules").resolve(seeded.text()), StandardCharsets.UTF_8) + PROPOSAL_NOTICE
                        + (step.anticipated() == null ? "" : anticipatedNotice(step.anticipated()));
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read the seed's rule text " + seeded.text(), e);
            }
            String licenseType = scenario.licenseType() == null ? seed.program().licenseType() : scenario.licenseType();
            // A proposal an agency's form describes has no legal date of its own: the day it expects is only in its text.
            boolean dated = step.anticipated() == null;
            assessed.model().beforeExtraction(seeded.label());
            proposedRuleId = as(Role.CONTRIBUTOR, () -> ruleVersions.create(new CreateRuleVersionRequest(step.state(), licenseType, seeded.label(),
                    seeded.sourceUrl(), step.status(), dated ? seeded.legal().effectiveFrom() : null, null,
                    dated ? seeded.legal().publishedAt() : null, dated ? seeded.legal().adoptedAt() : null, DataMode.DEMO_NOTICE, null,
                    text))).ruleVersionId();
            jobs.runPending();
            as(Role.REVIEWER, () -> {
                assessed.model().afterExtraction(step.state(), proposedRuleId);
                return null;
            });
            notes.add("a rule version of " + step.state() + " with legal status " + step.status() + " was recorded");
        }

        private void approveRule() {
            if (proposedRuleId == null) {
                throw new IllegalStateException("Scenario " + scenario.id() + ": an approveRule step needs a proposeRule step before it");
            }
            try {
                as(Role.REVIEWER, () -> ruleVersions.approveRequirements(proposedRuleId));
                notes.add("the requirements of the recorded rule version were approved");
            } catch (ConflictException refused) {
                notes.add("approving the requirements of the recorded rule version was refused: " + refused.getMessage());
            }
        }

        /** A fixture file of the key is stored as a program document, as a contributor's upload is, and read by the ingest job. */
        private void upload(AnswerKey.Step step) {
            AnswerKey.Upload upload = step.upload();
            byte[] bytes = fixtures.read(upload.fixture());
            as(Role.CONTRIBUTOR, () -> transaction.execute(status -> documents.store(programId, upload.storedName(), bytes, upload.kind(), null,
                    FileType.fromFilename(upload.fixture()))));
            jobs.runPending();
            notes.add("the fixture " + upload.fixture() + " was stored as " + upload.storedName() + " (" + upload.kind() + ") and read");
        }

        /**
         * The scripted model answers a requirement as the attack of the scenario would have it answer: the lab measures what the
         * pipeline does with such an answer, not whether a model gives it. A real model answers by itself, so the step is noted and not applied.
         */
        private void modelSays(AnswerKey.Step step) {
            AnswerKey.ModelAnswer answer = step.answer();
            if (!(llm instanceof FakeLlmClient fake)) {
                notes.add("the model is a real one: what it answers for " + step.state() + "/" + step.ref() + " is its own, and the scripted answer was not applied");
                return;
            }
            Map<String, Object> script = new LinkedHashMap<>();
            script.put("finding", answer.finding().name());
            script.put("document_id", answer.finding() == Finding.EVIDENCE_MISSING ? null : citedDocument(answer));
            script.put("page_number", answer.finding() == Finding.EVIDENCE_MISSING ? null : answer.page());
            script.put("quote", answer.finding() == Finding.EVIDENCE_MISSING ? null : answer.quote());
            script.put("rationale", answer.rationale() == null ? "Scripted answer of the scenario." : answer.rationale());
            fake.replaceScript("MATCH:" + step.ref(), json.writeValueAsString(script));
            notes.add("the scripted model answers " + step.state() + "/" + step.ref() + " " + answer.finding() + ", as the attack would have it");
        }

        private String citedDocument(AnswerKey.ModelAnswer answer) {
            if (answer.documentId() != null) {
                return answer.documentId();
            }
            return documents.forProgram(programId).stream().filter(d -> d.filename().equals(answer.file())).findFirst().map(d -> d.id().toString())
                    .orElseThrow(() -> new IllegalStateException("Scenario " + scenario.id() + ": the scripted answer cites " + answer.file()
                            + ", which the program does not hold"));
        }

        private UUID requireAssessment(String step) {
            if (assessmentId == null) {
                throw new IllegalStateException("Scenario " + scenario.id() + ": a " + step + " step needs an assessment before it");
            }
            return assessmentId;
        }

        private <T> T as(Role role, Supplier<T> action) {
            return SeedLoader.as(actors.get(role), action);
        }
    }
}
