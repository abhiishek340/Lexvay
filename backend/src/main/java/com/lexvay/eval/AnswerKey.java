package com.lexvay.eval;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.lexvay.assessment.Finding;
import com.lexvay.document.DocumentKind;
import com.lexvay.rule.LegalStatus;
import com.lexvay.rule.RequirementType;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shape of eval/keys/&lt;key-id&gt;.yml: what qualified people, labelling on their own, say each requirement of one program's
 * approved rule versions finds in that program's documents. The file is validated against eval/keys/schema.json first
 * ({@link AnswerKeys}); {@link #problems()} checks what a schema cannot say, such as a span that names no document of the bundle.
 *
 * <p>A key labels either the seeded program as the seed loads it ({@code requirements}), or situations the lab builds from the
 * seeded curriculum and a declared list of steps ({@code scenarios}, EV-3), or both.
 *
 * @param split the key is either tuned against ({@code dev}) or frozen and read only by a deliberate holdout run ({@code holdout})
 * @param requirements the labels of the seeded program as loaded; empty for a key that has only scenarios
 * @param scenarios the situations the lab builds and the labels each one is read against; empty for a key without any
 */
public record AnswerKey(Split split, Provenance provenance, List<Requirement> requirements, List<Scenario> scenarios)
        implements RequirementList {

    public AnswerKey {
        requirements = requirements == null ? List.of() : requirements;
        scenarios = scenarios == null ? List.of() : scenarios;
    }

    public AnswerKey(Split split, Provenance provenance, List<Requirement> requirements) {
        this(split, provenance, requirements, List.of());
    }

    public enum Split {
        dev, holdout
    }

    public enum Severity {
        CRITICAL, STANDARD
    }

    /** The finding a labeller may give; unlike the system, a person may call a requirement not applicable to the program. */
    public enum Expected {
        EVIDENCE_FOUND(Finding.EVIDENCE_FOUND), EVIDENCE_MISSING(Finding.EVIDENCE_MISSING), AMBIGUOUS(Finding.AMBIGUOUS),
        NOT_APPLICABLE(null);

        private final Finding finding;

        Expected(Finding finding) {
            this.finding = finding;
        }

        /** The system's finding this label stands for; null for NOT_APPLICABLE, which the system cannot say. */
        public Finding finding() {
            return finding;
        }

        /** True when a person decided the requirement is covered or not covered, which is what an abstention is measured against. */
        public boolean decided() {
            return this == EVIDENCE_FOUND || this == EVIDENCE_MISSING;
        }
    }

    /** Who labelled, when, and from what. No names: a role says what qualified the labeller. */
    public record Provenance(boolean fictional, LocalDate date, List<Labeller> labellers, SourceBundle sourceBundle) {
    }

    public record Labeller(String id, String role, boolean independent) {
    }

    /**
     * What the labellers read: the program, the approved rule versions and the documents, by content hash. {@code fixtures} are the
     * synthetic files a scenario adds to the program (SEC-11, D-831), by content hash; a key without any leaves them out.
     */
    public record SourceBundle(Program program, List<RuleVersion> ruleVersions, List<BundleDocument> documents, List<BundleDocument> fixtures) {

        public SourceBundle {
            fixtures = fixtures == null ? List.of() : fixtures;
        }

        public SourceBundle(Program program, List<RuleVersion> ruleVersions, List<BundleDocument> documents) {
            this(program, ruleVersions, documents, List.of());
        }
    }

    public record Program(String name, String catalogYear) {
    }

    public record RuleVersion(String jurisdiction, String label, LocalDate effectiveFrom) {
    }

    public record BundleDocument(String file, String sha256) {
    }

    /** A passage a labeller accepts as evidence: a character range of one page of one document. */
    public record Span(String document, int page, int charStart, int charEnd) {

        /** Two spans match when the shared characters are at least this share of the shorter span. */
        static final double MINIMUM_OVERLAP = 0.5;

        public boolean overlaps(String otherDocument, int otherPage, int otherStart, int otherEnd) {
            if (!document.equals(otherDocument) || page != otherPage) {
                return false;
            }
            int shared = Math.min(charEnd, otherEnd) - Math.max(charStart, otherStart);
            int shorter = Math.min(charEnd - charStart, otherEnd - otherStart);
            return shared > 0 && shorter > 0 && (double) shared / shorter >= MINIMUM_OVERLAP;
        }
    }

    /**
     * A situation the lab builds for the labels it holds: an academic export brings the seeded curriculum in as a program of
     * {@code licenseType} (the seed's, when null) with {@code states} as its target states, the steps run in order through the
     * services a person's actions use, and the answers are read from the program's last assessment (EV-3, D-702).
     */
    public record Scenario(String id, String title, List<String> states, String licenseType, List<Step> steps, List<Requirement> requirements) {

        public Scenario {
            steps = steps == null ? List.of() : steps;
        }
    }

    public enum StepKind {
        withdraw, newVersion, assess, accept, supersede, rerun, catalog, proposeRule, approveRule, upload, modelSays
    }

    /**
     * One thing that happens in a scenario. Which fields a kind uses: {@code withdraw} the codes of {@code courses} and the file
     * names of {@code documents} an export withdraws; {@code newVersion} the file names of {@code documents} the institution gives a
     * second version, a later file that says nothing about the course's content, beside the first; {@code assess} an optional {@code asOf}; {@code accept} the {@code state}
     * and {@code ref} of the finding a reviewer accepts; {@code supersede} and {@code rerun} the {@code state} whose seeded
     * revision is added and re-run; {@code catalog} the page {@code file} and its {@code text}, read and every proposal accepted;
     * {@code proposeRule} a rule version of {@code state} with legal {@code status} and, when {@code anticipated} is given, the
     * text of an agency's proposal that says it MAY become effective on that day and that the day is not the effective date
     * (LAW-1); {@code approveRule} an attempt to approve it; {@code upload} a fixture file of the key stored as a program document and read;
     * {@code modelSays} what the scripted model answers for {@code state}/{@code ref}, as the attack a scenario sets up would have it
     * answer (a real model answers by itself and the step is noted, not applied).
     */
    public record Step(StepKind step, List<String> courses, List<String> documents, String state, String ref, LocalDate asOf,
                       String file, String text, LegalStatus status, LocalDate anticipated, Upload upload, ModelAnswer answer) {

        public Step {
            courses = courses == null ? List.of() : courses;
            documents = documents == null ? List.of() : documents;
        }
    }

    /**
     * A fixture file stored as a program document: {@code fixture} names the file in the key's fixtures folder, {@code name} the file name
     * it is stored under (the fixture's own name when null) and {@code kind} the kind of document.
     */
    public record Upload(String fixture, String name, DocumentKind kind) {

        public String storedName() {
            return name == null ? fixture : name;
        }
    }

    /**
     * What the scripted model returns for a requirement: the document is a seed or fixture file name in {@code file}, or an id that
     * names no document in {@code documentId} (a forged one); {@code page} and {@code quote} are the cited page and the quote.
     */
    public record ModelAnswer(Finding finding, String file, String documentId, Integer page, String quote, String rationale) {
    }

    /** Recorded when two labellers disagreed: what each said and the final label, which is the one the requirement carries. */
    public record Adjudication(List<Label> labels, @JsonProperty("final") Expected finalLabel, String adjudicator) {
    }

    public record Label(String labeller, Expected finding) {
    }

    public record Requirement(String ref, String jurisdiction, String title, String text, RequirementType type,
                              Golden.Numeric numeric, List<String> searchTerms, Expected expected, Severity severity,
                              List<Span> spans, String notes, Adjudication adjudication) implements RequirementList.Item {

        public Requirement {
            searchTerms = searchTerms == null ? List.of() : searchTerms;
            spans = spans == null ? List.of() : spans;
        }

        public String key() {
            return Golden.key(jurisdiction, ref);
        }
    }

    /** The labels of the program as seeded and of every scenario. */
    public List<Requirement> allRequirements() {
        List<Requirement> all = new ArrayList<>(requirements);
        scenarios.forEach(s -> all.addAll(s.requirements()));
        return all;
    }

    /** One approved requirement per state and ref: scenarios label the same seeded requirements, each in its own situation. */
    @Override
    public JsonNode requirementList(String jurisdiction, ObjectMapper json) {
        Map<String, Requirement> distinct = new LinkedHashMap<>();
        allRequirements().forEach(r -> distinct.putIfAbsent(r.key(), r));
        return RequirementList.of(List.copyOf(distinct.values()), jurisdiction, json);
    }

    /** What is wrong with the key beyond its shape; empty means the key is internally consistent. */
    public List<String> problems() {
        List<String> out = new ArrayList<>();
        Set<String> documents = new HashSet<>();
        provenance.sourceBundle().documents().forEach(d -> documents.add(d.sha256()));
        Set<String> fixtures = new HashSet<>();
        provenance.sourceBundle().fixtures().forEach(f -> fixtures.add(f.file()));
        Set<String> labellers = new HashSet<>();
        provenance.labellers().forEach(l -> labellers.add(l.id()));
        if (allRequirements().isEmpty()) {
            out.add("the key labels no requirement");
        }
        out.addAll(requirementProblems("", requirements, documents, labellers));
        Set<String> ids = new HashSet<>();
        Map<String, Requirement> first = new LinkedHashMap<>();
        requirements.forEach(r -> first.putIfAbsent(r.key(), r));
        for (Scenario scenario : scenarios) {
            String where = "scenario " + scenario.id() + ": ";
            if (!ids.add(scenario.id())) {
                out.add(where + "the id appears twice");
            }
            if (scenario.states().isEmpty()) {
                out.add(where + "names no target state");
            }
            if (scenario.requirements().isEmpty()) {
                out.add(where + "labels no requirement");
            }
            scenario.steps().forEach(step -> out.addAll(stepProblems(where, step, fixtures)));
            out.addAll(requirementProblems(where, scenario.requirements(), documents, labellers));
            for (Requirement r : scenario.requirements()) {
                Requirement earlier = first.putIfAbsent(r.key(), r);
                if (earlier != null && !sameQuestion(earlier, r)) {
                    out.add(where + r.key() + " asks something else than it does elsewhere in the key (text, type or numeric rule)");
                }
            }
        }
        return out;
    }

    private static boolean sameQuestion(Requirement a, Requirement b) {
        return a.text().equals(b.text()) && a.type() == b.type() && Objects.equals(a.numeric(), b.numeric());
    }

    private static List<String> stepProblems(String where, Step step, Set<String> fixtures) {
        List<String> out = new ArrayList<>();
        boolean needsTargets = step.step() == StepKind.withdraw && step.courses().isEmpty() && step.documents().isEmpty();
        boolean needsDocuments = step.step() == StepKind.newVersion && step.documents().isEmpty();
        boolean needsState = switch (step.step()) {
            case accept, supersede, rerun, proposeRule, modelSays -> step.state() == null;
            default -> false;
        };
        if (needsTargets) {
            out.add(where + "a withdraw step names no course and no document");
        }
        if (needsDocuments) {
            out.add(where + "a newVersion step names no document");
        }
        if (needsState) {
            out.add(where + "a " + step.step() + " step needs a state");
        }
        if (step.step() == StepKind.accept && step.ref() == null) {
            out.add(where + "an accept step needs the ref of the requirement");
        }
        if (step.step() == StepKind.catalog && (step.file() == null || step.text() == null)) {
            out.add(where + "a catalog step needs a file name and its text");
        }
        if (step.step() == StepKind.proposeRule && step.status() == null) {
            out.add(where + "a proposeRule step needs a legal status");
        }
        if (step.step() == StepKind.upload) {
            if (step.upload() == null || step.upload().fixture() == null || step.upload().kind() == null) {
                out.add(where + "an upload step needs a fixture and a kind of document");
            } else if (!fixtures.contains(step.upload().fixture())) {
                out.add(where + "an upload step names the fixture " + step.upload().fixture() + ", which is not in the source bundle");
            }
        }
        if (step.step() == StepKind.modelSays) {
            ModelAnswer answer = step.answer();
            if (step.ref() == null || answer == null || answer.finding() == null) {
                out.add(where + "a modelSays step needs a ref and an answer with a finding");
            } else if (answer.finding() != Finding.EVIDENCE_MISSING && (answer.page() == null || answer.quote() == null
                    || (answer.file() == null) == (answer.documentId() == null))) {
                out.add(where + "a modelSays step that cites needs a page, a quote and either a file or a document id");
            }
        }
        return out;
    }

    private static List<String> requirementProblems(String scope, List<Requirement> list, Set<String> documents, Set<String> labellers) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Requirement r : list) {
            String where = scope + r.key();
            if (!seen.add(r.key())) {
                out.add(where + " appears twice");
            }
            if (r.type().isNumeric() != (r.numeric() != null)) {
                out.add(where + (r.type().isNumeric() ? " is numeric but has no numeric rule" : " is not numeric but has a numeric rule"));
            }
            boolean mustHaveSpan = r.expected() == Expected.EVIDENCE_FOUND;
            boolean mustHaveNone = r.expected() == Expected.EVIDENCE_MISSING || r.expected() == Expected.NOT_APPLICABLE;
            if (mustHaveSpan && r.spans().isEmpty()) {
                out.add(where + " is EVIDENCE_FOUND but accepts no evidence span");
            }
            if (mustHaveNone && !r.spans().isEmpty()) {
                out.add(where + " is " + r.expected() + " but accepts an evidence span");
            }
            for (Span span : r.spans()) {
                if (!documents.contains(span.document())) {
                    out.add(where + " has a span in a document that is not in the source bundle: " + span.document());
                }
                if (span.page() < 1 || span.charStart() < 0 || span.charEnd() <= span.charStart()) {
                    out.add(where + " has a span with an impossible range");
                }
            }
            if (r.adjudication() != null) {
                out.addAll(adjudicationProblems(where, r, labellers));
            }
        }
        return out;
    }

    private static List<String> adjudicationProblems(String where, Requirement r, Set<String> labellers) {
        List<String> out = new ArrayList<>();
        Adjudication a = r.adjudication();
        if (a.finalLabel() != r.expected()) {
            out.add(where + " is adjudicated to " + a.finalLabel() + " but carries " + r.expected());
        }
        if (a.labels().stream().map(Label::finding).distinct().count() < 2) {
            out.add(where + " is adjudicated but the labellers did not disagree");
        }
        a.labels().stream().map(Label::labeller).filter(id -> !labellers.contains(id))
                .forEach(id -> out.add(where + " names labeller " + id + ", who is not in the provenance"));
        return out;
    }
}
