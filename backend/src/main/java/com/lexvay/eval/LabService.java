package com.lexvay.eval;

import com.lexvay.assessment.AssessmentService;
import com.lexvay.assessment.Mapping;
import com.lexvay.document.DocumentService;
import com.lexvay.llm.LlmCallBlockedException;
import com.lexvay.llm.LlmClient;
import com.lexvay.pathway.PathwayCoverage;
import com.lexvay.pathway.PathwayRepository;
import com.lexvay.seed.SeedManifest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The evaluation lab beside {@code make eval} (D-621): scores the pipeline, and optionally a generic model, against answer
 * keys whose labels were made independently of the system. It reuses {@link EvalService} to seed and assess a fresh tenant,
 * so the pipeline under test is the one {@code make eval} runs; this class only reads what it stored and scores it with
 * {@link LabScorer}. The key's program and rule versions must be the ones the seed holds: a key written for sources this
 * checkout does not have is refused, never scored against something else. A key with scenarios (EV-3, D-702) has each situation
 * built in a tenant of its own by {@link ScenarioBuilder} before its labels are read, and every key is also scored on its own.
 */
@Service
public class LabService {

    private static final String NO_BASELINE_FOR_SCENARIOS = "the generic model is not asked about a key with scenarios: it knows nothing of the withdrawals, dates and rule status they set up";

    /** What one key's assessment produced. {@code baseline} is null when the baseline was not run for it. */
    private record KeyRun(List<LabScorer.Row> rows, Ratio quoteVerification, EvalReport.Usage usage, List<String> notes,
                          BaselineRun baseline) {
    }

    /** The generic model's answers for one key, or, when the product refused a call, the reason in {@code blocked}. */
    private record BaselineRun(List<LabScorer.Row> rows, Ratio quoteVerification, EvalReport.Usage usage, List<String> notes,
                               String blocked) {

        static BaselineRun blocked(String reason) {
            return new BaselineRun(List.of(), new Ratio(0, 0), null, List.of(), reason);
        }
    }

    private final EvalService eval;
    private final AssessmentService assessments;
    private final EvalRepository repository;
    private final PathwayRepository pathways;
    private final GenericBaseline baseline;
    private final ScenarioBuilder scenarios;
    private final LlmClient llm;
    private final Clock clock;

    LabService(EvalService eval, AssessmentService assessments, EvalRepository repository, PathwayRepository pathways,
               GenericBaseline baseline, ScenarioBuilder scenarios, LlmClient llm, Clock clock) {
        this.eval = eval;
        this.assessments = assessments;
        this.repository = repository;
        this.pathways = pathways;
        this.baseline = baseline;
        this.scenarios = scenarios;
        this.llm = llm;
        this.clock = clock;
    }

    /**
     * @param keys         the keys of one split, already checked by {@link AnswerKeys}
     * @param withBaseline compare with the generic model; reported as blocked, never invented, when the model is the scripted one
     */
    public LabReport run(Path seedDir, AnswerKey.Split split, List<AnswerKeys.Loaded> keys, LabThresholds thresholds, boolean withBaseline) {
        if (keys.isEmpty()) {
            throw new IllegalStateException("There is no " + split + " answer key to run");
        }
        EvalReport.Mode mode = eval.mode();
        boolean askBaseline = withBaseline && mode.live();
        Set<String> seedHashes = seedHashes(seedDir);
        SeedManifest.Tenant seed = eval.demoTenant(seedDir);
        keys.forEach(k -> requireBundle(k, seed, seedHashes));
        List<KeyRun> runs = keys.stream().map(k -> measureKey(seedDir, seed, k, askBaseline)).toList();

        LabScorer.Score pipelineScore = LabScorer.score(runs.stream().flatMap(r -> r.rows().stream()).toList());
        LabReport.Measured pipeline = new LabReport.Measured(pipelineScore, totalRatio(runs.stream().map(KeyRun::quoteVerification).toList()),
                totalUsage(runs.stream().map(KeyRun::usage).toList()), runs.stream().flatMap(r -> r.rows().stream()).toList(),
                runs.stream().flatMap(r -> r.notes().stream()).toList());
        List<String> breaches = new ArrayList<>(thresholds.breaches(pipelineScore.overall()));
        List<LabReport.KeyResult> perKey = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            AnswerKeys.Loaded k = keys.get(i);
            KeyRun r = runs.get(i);
            LabReport.Measured own = new LabReport.Measured(LabScorer.score(r.rows()), r.quoteVerification(), r.usage(), r.rows(), r.notes());
            breaches.addAll(thresholds.breaches(k.id(), own.score().overall()));
            perKey.add(new LabReport.KeyResult(k.id(), own, baselineOf(withBaseline, askBaseline, List.of(r))));
        }
        if (!pipeline.quoteVerification().isComplete() && pipeline.quoteVerification().denominator() > 0) {
            breaches.add("quote verification " + pipeline.quoteVerification().percent() + " is below 100.0 %");
        }
        return new LabReport(mode, llm.modelId(), llm.endpointHost().orElse(null), LocalDate.now(clock), split, keys, pipeline,
                baselineOf(withBaseline, askBaseline, runs), perKey, thresholds, breaches);
    }

    /**
     * The comparison over the given keys' runs, pooled: the generic model is asked about the keys without scenarios only, since
     * it knows nothing of what a scenario does to the sources; the others are named in a note.
     */
    private static LabReport.Baseline baselineOf(boolean asked, boolean ran, List<KeyRun> runs) {
        if (!asked) {
            return LabReport.Baseline.notRequested();
        }
        if (!ran) {
            return LabReport.Baseline.blocked("needs a model");
        }
        List<BaselineRun> baselines = runs.stream().map(KeyRun::baseline).filter(Objects::nonNull).toList();
        if (baselines.isEmpty()) {
            return LabReport.Baseline.blocked(NO_BASELINE_FOR_SCENARIOS);
        }
        return baselines.stream().filter(b -> b.blocked() != null).findFirst().map(b -> LabReport.Baseline.blocked(b.blocked()))
                .orElseGet(() -> LabReport.Baseline.measured(new LabReport.Measured(
                        LabScorer.score(baselines.stream().flatMap(b -> b.rows().stream()).toList()),
                        totalRatio(baselines.stream().map(BaselineRun::quoteVerification).toList()),
                        totalUsage(baselines.stream().map(BaselineRun::usage).toList()),
                        baselines.stream().flatMap(b -> b.rows().stream()).toList(),
                        Stream.concat(baselines.stream().flatMap(b -> b.notes().stream()), skippedNote(runs.size() - baselines.size()).stream()).toList())));
    }

    private static List<String> skippedNote(long skipped) {
        return skipped == 0 ? List.of() : List.of(skipped + " key" + (skipped == 1 ? "" : "s") + " with scenarios " + (skipped == 1 ? "is" : "are")
                + " not in this column: " + NO_BASELINE_FOR_SCENARIOS);
    }

    /**
     * One key: its labels of the seeded program, assessed once in a fresh tenant, and each of its scenarios, built in a fresh tenant
     * of its own. The generic model is asked about the first part only, and only for a key without scenarios.
     */
    private KeyRun measureKey(Path seedDir, SeedManifest.Tenant seed, AnswerKeys.Loaded loaded, boolean askBaseline) {
        AnswerKey key = loaded.key();
        boolean compare = askBaseline && key.scenarios().isEmpty();
        List<KeyRun> parts = new ArrayList<>();
        if (!key.requirements().isEmpty()) {
            parts.add(eval.assessed(seedDir, key, a -> measure(a, loaded, null, key.requirements(),
                    assessments.require(a.assessmentId()).programId(), List.of(), compare)));
        }
        for (AnswerKey.Scenario scenario : key.scenarios()) {
            parts.add(eval.assessed(seedDir, key, a -> measureScenario(a, loaded, seed, seedDir, scenario)));
        }
        return merge(parts);
    }

    /** Builds a scenario in the tenant the seed loaded and scores its labels against what the pipeline then answers. */
    private KeyRun measureScenario(EvalService.Assessed seeded, AnswerKeys.Loaded loaded, SeedManifest.Tenant seed, Path seedDir,
                                   AnswerKey.Scenario scenario) {
        ScenarioBuilder.Built built = scenarios.build(seeded, seed, seedDir, loaded.scenarioFixtures(), scenario);
        List<String> notes = built.notes().stream().map(n -> "scenario " + scenario.id() + ": " + n).toList();
        EvalService.Assessed answered = new EvalService.Assessed(seeded.mode(), seeded.spec(), built.assessmentId(), seeded.model());
        return measure(answered, loaded, scenario.id(), scenario.requirements(), built.programId(), notes, false);
    }

    /**
     * Reads the finished assessment (none, when a scenario was refused one) and scores {@code labels} against it, then, when asked,
     * puts the same questions to the generic model.
     */
    private KeyRun measure(EvalService.Assessed assessed, AnswerKeys.Loaded loaded, String scenario, List<AnswerKey.Requirement> labels,
                           UUID programId, List<String> notes, boolean askBaseline) {
        UUID assessmentId = assessed.assessmentId();
        List<Mapping> mappings = assessmentId == null ? List.of() : assessments.mappings(assessmentId, null).mappings();
        List<EvalRepository.PageText> pages = repository.pages();
        PathwayCoverage pathway = new PathwayCoverage(pathways.activeGroups(programId));
        Map<UUID, EvalRepository.PageText> documents = new HashMap<>();
        pages.forEach(p -> documents.putIfAbsent(p.documentId(), p));
        Map<String, LabScorer.Answer> answers = new HashMap<>();
        for (Mapping m : mappings) {
            answers.put(Golden.key(m.jurisdiction(), m.requirement().ref()), answer(m, documents, pathway));
        }
        List<LabScorer.Row> rows = rows(loaded, scenario, labels, answers);
        // A scenario labels the requirements it is about and no others, so only the seeded program's unlabelled ones are worth a note.
        long unlabelled = mappings.stream().map(m -> Golden.key(m.jurisdiction(), m.requirement().ref()))
                .filter(k -> labels.stream().noneMatch(r -> r.key().equals(k))).count();
        List<String> allNotes = new ArrayList<>(notes);
        if (unlabelled > 0 && scenario == null) {
            allNotes.add(unlabelled + " requirements of the assessment have no label in key " + loaded.id() + " and are not scored");
        }
        Ratio quotes = EvalScorer.verifiedQuotes(repository.spans(), new ArrayList<>());
        EvalReport.Usage usage = assessmentId == null ? eval.usage(repository.modelUse(false), Duration.ZERO) : eval.pipelineUsage(assessmentId);
        BaselineRun compared = askBaseline ? compare(assessmentId, loaded, mappings, pages, pathway) : null;
        return new KeyRun(rows, quotes, usage, allNotes, compared);
    }

    /** The parts of one key (as seeded, then each scenario) as one run; the baseline is that of the part that has one. */
    private static KeyRun merge(List<KeyRun> parts) {
        return new KeyRun(parts.stream().flatMap(p -> p.rows().stream()).toList(), totalRatio(parts.stream().map(KeyRun::quoteVerification).toList()),
                totalUsage(parts.stream().map(KeyRun::usage).toList()), parts.stream().flatMap(p -> p.notes().stream()).toList(),
                parts.stream().map(KeyRun::baseline).filter(Objects::nonNull).findFirst().orElse(null));
    }

    private static List<LabScorer.Row> rows(AnswerKeys.Loaded loaded, String scenario, List<AnswerKey.Requirement> labels,
                                            Map<String, LabScorer.Answer> answers) {
        return labels.stream()
                .map(r -> new LabScorer.Row(loaded.id(), scenario, r, answers.getOrDefault(r.key(), LabScorer.Answer.NONE))).toList();
    }

    /** The finding and the located evidence the pipeline stored for one requirement. */
    private static LabScorer.Answer answer(Mapping mapping, Map<UUID, EvalRepository.PageText> documents, PathwayCoverage pathway) {
        Mapping.Evidence e = mapping.evidence();
        if (e == null) {
            return new LabScorer.Answer(mapping.finding(), null);
        }
        EvalRepository.PageText document = documents.get(e.documentId());
        return new LabScorer.Answer(mapping.finding(), new LabScorer.Cited(document.sha256(), e.pageNumber(), e.charStart(), e.charEnd(),
                document.onEveryPath(pathway)));
    }

    /**
     * The generic model's answers for the same requirements. A call the product refuses (the spend gate, for a billed model) is
     * not an error of the run: it leaves the comparison blocked, with the reason, and the pipeline's numbers stand.
     */
    private BaselineRun compare(UUID assessmentId, AnswerKeys.Loaded loaded, List<Mapping> mappings, List<EvalRepository.PageText> pages,
                                PathwayCoverage pathway) {
        GenericBaseline.Run run;
        try {
            run = baseline.run(assessmentId, mappings, pages, pathway);
        } catch (LlmCallBlockedException blocked) {
            return BaselineRun.blocked(blocked.getMessage());
        }
        EvalRepository.ModelUse use = repository.modelUse(true);
        List<String> notes = List.of("key " + loaded.id() + ": the model was given " + run.pagesGiven() + " of " + run.pagesTotal()
                + " pages (token budget); " + run.unusableAnswers() + " of " + mappings.size() + " answers were unusable");
        return new BaselineRun(rows(loaded, null, loaded.key().requirements(), run.answers()), run.quoteVerification(), eval.usage(use, Duration.ofMillis(use.durationMs())),
                notes, null);
    }

    /** A key written for other sources than the seed holds is refused: the labels would be scored against something else. */
    private static void requireBundle(AnswerKeys.Loaded loaded, SeedManifest.Tenant demo, Set<String> seedHashes) {
        AnswerKey.SourceBundle bundle = loaded.key().provenance().sourceBundle();
        List<String> missing = new ArrayList<>();
        if (!bundle.program().name().equals(demo.program().name()) || !bundle.program().catalogYear().equals(demo.program().catalogYear())) {
            missing.add("program " + bundle.program().name() + " " + bundle.program().catalogYear());
        }
        Set<String> seedRuleVersions = new HashSet<>();
        demo.ruleVersions().forEach(v -> seedRuleVersions.add(v.jurisdiction() + "|" + v.label() + "|" + v.legal().effectiveFrom()));
        bundle.ruleVersions().stream().filter(v -> !seedRuleVersions.contains(v.jurisdiction() + "|" + v.label() + "|" + v.effectiveFrom()))
                .forEach(v -> missing.add("rule version " + v.label() + " effective " + v.effectiveFrom()));
        bundle.documents().stream().filter(d -> !seedHashes.contains(d.sha256())).forEach(d -> missing.add("document " + d.file() + " " + d.sha256()));
        if (!missing.isEmpty()) {
            throw new IllegalStateException("BLOCKED: answer key " + loaded.id() + " was written for sources this checkout does not hold ("
                    + String.join("; ", missing) + "). Loading real sources is not possible here: the seed is fictional and is the only source.");
        }
    }

    private static Set<String> seedHashes(Path seedDir) {
        try (Stream<Path> files = Files.list(seedDir.resolve("pdf"))) {
            Set<String> hashes = new HashSet<>();
            for (Path file : files.toList()) {
                hashes.add(DocumentService.sha256(Files.readAllBytes(file)));
            }
            return hashes;
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the seed documents in " + seedDir, e);
        }
    }

    private static Ratio totalRatio(List<Ratio> ratios) {
        return new Ratio(ratios.stream().mapToInt(Ratio::numerator).sum(), ratios.stream().mapToInt(Ratio::denominator).sum());
    }

    /** Model use added up over keys; the cost is unknown when the model of any of them has no price. */
    private static EvalReport.Usage totalUsage(List<EvalReport.Usage> usages) {
        BigDecimal cost = usages.stream().anyMatch(u -> u.cost() == null) ? null
                : usages.stream().map(EvalReport.Usage::cost).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new EvalReport.Usage(usages.stream().mapToInt(EvalReport.Usage::calls).sum(),
                usages.stream().mapToLong(EvalReport.Usage::inputTokens).sum(), usages.stream().mapToLong(EvalReport.Usage::outputTokens).sum(),
                usages.stream().anyMatch(EvalReport.Usage::tokensEstimated), cost,
                usages.stream().map(EvalReport.Usage::wallTime).reduce(Duration.ZERO, Duration::plus));
    }
}
