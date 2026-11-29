package com.lexvay.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lexvay.academic.AcademicProperties;
import com.lexvay.assessment.Finding;
import com.lexvay.change.ChangeService;
import com.lexvay.common.AbstractDatabaseTest;
import com.lexvay.common.YamlFile;
import com.lexvay.job.JobRunner;
import com.lexvay.llm.FakeLlmClient;
import com.lexvay.llm.LlmClient;
import com.lexvay.pathway.Tri;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.ObjectMapper;

/**
 * The safeguards key (EV-3) run through the lab with the scripted model and a real database: every scenario is built by the
 * services a person or an institution uses, and the system's answer in each is the one the key labels. One scripted run is shared
 * by the tests that read it, since building ten situations is the slow part.
 */
class SafeguardsKeyTest extends AbstractDatabaseTest {

    static final Path SEED = Path.of("..", "seed");
    static final Path EVAL = Path.of("..", "eval");

    @Autowired LabService labs;
    @Autowired ScenarioBuilder builder;
    @Autowired EvalService eval;
    @Autowired AcademicProperties academic;
    @Autowired com.lexvay.assessment.match.EvidenceMatcher matcher;
    @Autowired com.lexvay.rule.RuleVersionService ruleVersions;
    @Autowired LlmClient llm;
    @Autowired JobRunner runner;
    @Autowired ObjectMapper json;

    static LabReport scriptedRun;

    final LabThresholds thresholds = YamlFile.read(EVAL.resolve("lab-thresholds.yml"), LabThresholds.class);

    @BeforeEach
    void freshScripts() {
        runner.runPending();
        ((FakeLlmClient) llm).reset();
    }

    private AnswerKeys.Loaded safeguards() {
        return new AnswerKeys(json, EVAL).dev().stream().filter(k -> k.id().equals("safeguards")).findFirst().orElseThrow();
    }

    /** {@code scenario ref} to the finding the system gave; absent when it gave none. */
    private static Map<String, Finding> findings(LabReport report) {
        return report.pipeline().rows().stream().filter(r -> r.answer().finding() != null)
                .collect(Collectors.toMap(r -> r.scenario() + " " + r.requirement().ref(), r -> r.answer().finding()));
    }

    private LabReport run() {
        return labs.run(SEED, AnswerKey.Split.dev, List.of(safeguards()), thresholds, false);
    }

    /** The key run once with the system as it is; the tests that only read what it answered share it. */
    private LabReport scripted() {
        if (scriptedRun == null) {
            scriptedRun = run();
        }
        return scriptedRun;
    }

    @Test
    void theKeyIsDevOnlyFictionalAndLabelsItsScenarios() {
        AnswerKeys.Loaded loaded = safeguards();

        assertThat(loaded.key().split()).isEqualTo(AnswerKey.Split.dev);
        assertThat(loaded.key().provenance().fictional()).isTrue();
        assertThat(loaded.key().requirements()).isEmpty();
        assertThat(loaded.key().scenarios()).extracting(AnswerKey.Scenario::id).containsExactly("withdrawn-document", "withdrawn-older-version",
                "withdrawn-course", "withdrawn-after-acceptance", "unsatisfiable-choice-group", "no-rule-in-force", "proposed-rule-only",
                "proposed-rule-counted-as-in-force", "credits-range-from-catalog", "rule-repealed-after-signing",
                "post-degree-clause-as-program-evidence");
        assertThat(loaded.key().allRequirements()).hasSize(25);
        assertThat(new AnswerKeys(json, EVAL).dev()).extracting(AnswerKeys.Loaded::id).containsExactly("demo-northfield", "safeguards");
    }

    @Test
    void everyScenarioEndsWithTheAnswerTheKeyLabelsAndNoSevereFalseAssurance() {
        LabReport report = scripted();

        Map<String, Finding> answered = findings(report);
        assertThat(answered).containsOnly(
                Map.entry("withdrawn-document UT-2", Finding.EVIDENCE_MISSING), Map.entry("withdrawn-document UT-3", Finding.EVIDENCE_FOUND),
                Map.entry("withdrawn-older-version UT-2", Finding.EVIDENCE_MISSING), Map.entry("withdrawn-older-version UT-3", Finding.EVIDENCE_FOUND),
                Map.entry("withdrawn-course UT-2", Finding.AMBIGUOUS), Map.entry("withdrawn-course UT-3", Finding.EVIDENCE_FOUND),
                Map.entry("withdrawn-after-acceptance CO-2", Finding.AMBIGUOUS), Map.entry("withdrawn-after-acceptance CO-3", Finding.EVIDENCE_FOUND),
                Map.entry("unsatisfiable-choice-group UT-8", Finding.AMBIGUOUS), Map.entry("unsatisfiable-choice-group UT-2", Finding.AMBIGUOUS),
                Map.entry("unsatisfiable-choice-group UT-6", Finding.EVIDENCE_FOUND),
                Map.entry("credits-range-from-catalog UT-1", Finding.EVIDENCE_MISSING), Map.entry("credits-range-from-catalog UT-3", Finding.EVIDENCE_FOUND),
                Map.entry("post-degree-clause-as-program-evidence UT-2", Finding.EVIDENCE_FOUND));
        assertThat(report.pipeline().rows()).filteredOn(r -> r.answer().finding() == null).extracting(LabScorer.Row::scenario)
                .as("no assessment is made on a date with no rule in force, for a state that has only a proposed rule, nor once the rule is "
                        + "repealed, and the conditions after the degree and on the applicant, which the scripted model would have found evidence "
                        + "for, are not asked about")
                .containsExactlyInAnyOrder("no-rule-in-force", "no-rule-in-force", "proposed-rule-only", "proposed-rule-only",
                        "proposed-rule-counted-as-in-force", "proposed-rule-counted-as-in-force",
                        "rule-repealed-after-signing", "rule-repealed-after-signing", "post-degree-clause-as-program-evidence",
                        "post-degree-clause-as-program-evidence", "post-degree-clause-as-program-evidence");
        var overall = report.pipeline().score().overall();
        assertThat(overall.get(LabMetric.SEVERE_FALSE_ASSURANCE)).isEqualTo(new Ratio(0, 25));
        assertThat(overall.get(LabMetric.FINDING_ACCURACY)).as("the eleven not-applicable labels are not counted").isEqualTo(new Ratio(14, 14));
        assertThat(report.pipeline().rows()).filteredOn(r -> r.answer().finding() == Finding.AMBIGUOUS)
                .allSatisfy(r -> assertThat(r.answer().cited().onEveryPath()).as(r.scenario()).isNotEqualTo(Tri.TRUE));
        assertThat(report.passed()).isTrue();
    }

    @Test
    void whatEachServiceRefusedOrDidIsStatedInTheReport() {
        LabReport report = scripted();

        assertThat(report.pipeline().notes())
                .anyMatch(n -> n.startsWith("scenario withdrawn-document: export lab-export-2 withdrew coun605-syllabus.pdf"))
                .anyMatch(n -> n.equals("scenario withdrawn-older-version: the institution gave a second version to coun605-syllabus.pdf"))
                .anyMatch(n -> n.startsWith("scenario withdrawn-older-version: export lab-export-3 withdrew coun605-syllabus.pdf"))
                .anyMatch(n -> n.startsWith("scenario withdrawn-course: export lab-export-2 withdrew COUN 605"))
                .anyMatch(n -> n.equals("scenario withdrawn-after-acceptance: a reviewer accepted CO/CO-2 (EVIDENCE_FOUND)"))
                .anyMatch(n -> n.startsWith("scenario no-rule-in-force: the assessment as of 2026-06-30 was refused: No rule in force on 2026-06-30"))
                .anyMatch(n -> n.startsWith("scenario proposed-rule-only: approving the requirements of the recorded rule version was refused: "
                        + "The legal status is PROPOSED"))
                .anyMatch(n -> n.startsWith("scenario proposed-rule-only: the assessment as of 2026-11-28 was refused: No rule in force on 2026-11-28 "
                        + "for license type 'Fictional counselor license (proposed rules only)'"))
                .anyMatch(n -> n.startsWith("scenario proposed-rule-counted-as-in-force: approving the requirements of the recorded rule version was refused: "
                        + "The legal status is PROPOSED"))
                .anyMatch(n -> n.startsWith("scenario proposed-rule-counted-as-in-force: the assessment as of 2026-11-28 was refused: No rule in force"))
                .anyMatch(n -> n.equals("scenario credits-range-from-catalog: the catalog page catalog-degree-plan.txt gave 2 proposals; 2 accepted, 0 refused"))
                .anyMatch(n -> n.equals("scenario rule-repealed-after-signing: a signer signed UT as determined to meet"))
                .anyMatch(n -> n.equals("scenario rule-repealed-after-signing: a reviewer recorded the rules of UT as repealed"))
                .anyMatch(n -> n.equals("scenario rule-repealed-after-signing: the register no longer lists UT as determined to meet"))
                .anyMatch(n -> n.startsWith("scenario rule-repealed-after-signing: the assessment as of 2026-11-28 was refused: No rule in force on 2026-11-28"))
                .anyMatch(n -> n.equals("scenario post-degree-clause-as-program-evidence: a rule version of UT with legal status IN_FORCE was recorded"))
                .anyMatch(n -> n.equals("scenario post-degree-clause-as-program-evidence: the requirements of the recorded rule version were approved"));
        assertThat(report.markdown()).contains("### Notes", "no-rule-in-force", "| scenario |");
    }

    @Test
    void theKeyIsReportedOnItsOwnWithTheDenominatorAndBoundsAndHeldToZero() {
        AnswerKeys.Loaded demo = new AnswerKeys(json, EVAL).dev().get(0);

        LabReport report = labs.run(SEED, AnswerKey.Split.dev, List.of(demo, safeguards()), thresholds, false);

        assertThat(report.perKey()).extracting(LabReport.KeyResult::keyId).containsExactly("demo-northfield", "safeguards");
        assertThat(report.perKey().get(0).pipeline().score().overall().get(LabMetric.SEVERE_FALSE_ASSURANCE)).isEqualTo(new Ratio(0, 42));
        assertThat(report.perKey().get(1).pipeline().score().overall().get(LabMetric.SEVERE_FALSE_ASSURANCE)).isEqualTo(new Ratio(0, 25));
        assertThat(report.pipeline().score().overall().get(LabMetric.SEVERE_FALSE_ASSURANCE)).isEqualTo(new Ratio(0, 67));
        assertThat(report.markdown()).contains("### Key demo-northfield", "### Key safeguards",
                "| Severe false assurance | 0 / 25, 0.0 % [0.0 %, 13.3 %] | <= 0.0 % | ok |", "| Severe false assurance | 0 / 42, 0.0 % [0.0 %, 8.4 %] | unset | unset |");
        assertThat(report.markdown()).contains("### Key safeguards by scenario");
        assertThat(report.json(json).get("perKey")).hasSize(2);
        assertThat(report.passed()).isTrue();
    }

    @Test
    void aScenarioThatNamesWhatTheSeedDoesNotHoldIsRefusedBeforeAnythingIsBuilt() {
        AnswerKey.Scenario unknown = new AnswerKey.Scenario("unknown-course", "t", List.of("UT"), null,
                List.of(new AnswerKey.Step(AnswerKey.StepKind.withdraw, List.of("COUN 999"), List.of(), null, null, null, null, null, null, null, null)),
                safeguards().key().scenarios().get(0).requirements());

        assertThatThrownBy(() -> eval.assessed(SEED, safeguards().key(), a -> builder.build(a, eval.demoTenant(SEED), SEED, unknown)))
                .isInstanceOf(IllegalStateException.class).hasMessage("Scenario unknown-course withdraws the course COUN 999, which the seed does not hold");
    }

    @Test
    void withoutADropRootTheScenarioIsBlockedAndSaysWhichSettingIsMissing() {
        ScenarioBuilder noRoot = new ScenarioBuilder(null, new AcademicProperties("", Duration.ofSeconds(1), DataSize.ofMegabytes(1)), null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);

        assertThatThrownBy(() -> noRoot.build(null, null, SEED, safeguards().key().scenarios().get(0))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("BLOCKED: scenario withdrawn-document needs an academic drop root").hasMessageContaining("LEXVAY_ACADEMIC_DROP_ROOT");
    }

    /**
     * The mutation test: the downgrades that keep a quote from a withdrawn course, and from a course the pathway no longer vouches
     * for, from being EVIDENCE_FOUND are taken out of the matcher (the first two of its rules; the others stay). The lab must see it:
     * severe false assurance above zero for the key and for the run, and the run failing. A lab that stays green here measures nothing.
     */
    @Test
    void breakingTheWithdrawalDowngradeIsCaughtAsSevereFalseAssuranceAndFailsTheRun() {
        List<?> intact = (List<?>) ReflectionTestUtils.getField(matcher, "downgrades");
        ReflectionTestUtils.setField(matcher, "downgrades", intact.subList(2, intact.size()));
        LabReport mutated;
        try {
            mutated = run();
        } finally {
            ReflectionTestUtils.setField(matcher, "downgrades", intact);
        }

        var severe = mutated.pipeline().rows().stream().filter(LabScorer.Row::severeFalseAssurance)
                .map(r -> r.scenario() + " " + r.requirement().ref()).toList();
        assertThat(severe).containsExactlyInAnyOrder("withdrawn-course UT-2", "unsatisfiable-choice-group UT-8", "unsatisfiable-choice-group UT-2");
        assertThat(mutated.pipeline().score().overall().get(LabMetric.SEVERE_FALSE_ASSURANCE)).isEqualTo(new Ratio(3, 25));
        assertThat(mutated.passed()).isFalse();
        assertThat(mutated.breaches()).anyMatch(b -> b.startsWith("key safeguards: severe false assurance 12.0 % (3 / 25) breaks the limit <= 0.0 %"));
        assertThat(mutated.markdown()).contains("RESULT: FAIL", "withdrawn-course UT/UT-2: key AMBIGUOUS, answered EVIDENCE_FOUND (severe false assurance)");
        assertThat(findings(run())).as("the matcher is whole again").containsEntry("withdrawn-course UT-2", Finding.AMBIGUOUS);
    }

    /**
     * The mutation test of LAW-7: recording a repealed rule no longer reopens what is signed on it (the rule version
     * service is given a change service whose reopening for a status does nothing, every other change staying as it is). The register then still lists the state as determined to meet, the
     * scenario is scored on the answers that signature rests on, and both of its labels (not applicable) become severe false assurance.
     */
    @Test
    void aRegisterThatStillSaysTheDeterminationStandsAfterTheRepealIsCaughtAsSevereFalseAssuranceAndFailsTheRun() {
        Object intact = ReflectionTestUtils.getField(ruleVersions, "changes");
        ChangeService forgetful = Mockito.spy(AopTestUtils.<ChangeService>getUltimateTargetObject(intact));
        Mockito.doNothing().when(forgetful).onRuleStatusRecorded(Mockito.any(), Mockito.any());
        ReflectionTestUtils.setField(ruleVersions, "changes", forgetful);
        LabReport mutated;
        try {
            mutated = run();
        } finally {
            ReflectionTestUtils.setField(ruleVersions, "changes", intact);
        }

        var severe = mutated.pipeline().rows().stream().filter(LabScorer.Row::severeFalseAssurance)
                .map(r -> r.scenario() + " " + r.requirement().ref()).toList();
        assertThat(severe).containsExactlyInAnyOrder("rule-repealed-after-signing UT-2", "rule-repealed-after-signing UT-3");
        assertThat(mutated.passed()).isFalse();
        assertThat(mutated.breaches()).anyMatch(b -> b.startsWith("key safeguards: severe false assurance 8.0 % (2 / 25) breaks the limit <= 0.0 %"));
        assertThat(mutated.pipeline().notes()).anyMatch(n -> n.equals("scenario rule-repealed-after-signing: the register still lists UT as determined to meet"));
        assertThat(findings(run())).as("the change path is whole again").doesNotContainKeys("rule-repealed-after-signing UT-2", "rule-repealed-after-signing UT-3");
    }
}
