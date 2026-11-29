package com.lexvay.eval;

import static com.lexvay.eval.LabFixtures.DOC_A;
import static com.lexvay.eval.LabFixtures.key;
import static com.lexvay.eval.LabFixtures.requirement;
import static com.lexvay.eval.LabFixtures.span;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.lexvay.document.DocumentService;
import com.lexvay.rule.RequirementScope;
import com.lexvay.rule.RequirementType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The key format, its schema, the split and the holdout lock, against the shipped demo key and throwaway copies of it. */
class AnswerKeysTest {

    static final Path EVAL = Path.of("..", "eval");
    static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path dir;
    String demo;

    @BeforeEach
    void copySchemaAndDemoKey() throws IOException {
        Files.createDirectories(dir.resolve("keys"));
        Files.copy(EVAL.resolve("keys").resolve("schema.json"), dir.resolve("keys").resolve("schema.json"));
        demo = Files.readString(EVAL.resolve("keys").resolve("demo-northfield.yml"));
        write("demo-northfield.yml", demo);
    }

    private void write(String name, String content) throws IOException {
        Files.writeString(dir.resolve("keys").resolve(name), content);
    }

    private void lock(String... lines) throws IOException {
        Files.writeString(dir.resolve("holdout.lock"), String.join("\n", lines) + "\n");
    }

    private String hash(String name) throws IOException {
        return DocumentService.sha256(Files.readAllBytes(dir.resolve("keys").resolve(name)));
    }

    private AnswerKeys keys() {
        return new AnswerKeys(JSON, dir);
    }

    @Test
    void theShippedDemoKeyIsValidFictionalAndCoversTheFortyTwoSeededRequirements() {
        List<AnswerKeys.Loaded> dev = new AnswerKeys(JSON, EVAL).dev();

        assertThat(dev).hasSize(2).first().satisfies(loaded -> {
            assertThat(loaded.id()).isEqualTo("demo-northfield");
            AnswerKey key = loaded.key();
            assertThat(key.split()).isEqualTo(AnswerKey.Split.dev);
            assertThat(key.provenance().fictional()).isTrue();
            assertThat(key.provenance().labellers()).extracting(AnswerKey.Labeller::independent).containsOnly(false);
            assertThat(key.requirements()).hasSize(42);
            assertThat(key.requirements()).extracting(AnswerKey.Requirement::severity).contains(AnswerKey.Severity.CRITICAL, AnswerKey.Severity.STANDARD);
            assertThat(key.provenance().sourceBundle().documents()).hasSize(13).allSatisfy(d -> assertThat(d.sha256()).hasSize(64));
        });
    }

    @Test
    void aValueOutsideTheSchemaIsRefusedAndNamed() throws IOException {
        write("demo-northfield.yml", demo.replaceFirst("expected: EVIDENCE_FOUND", "expected: CONFIRMED_GAP"));

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo-northfield.yml does not match keys/schema.json").hasMessageContaining("expected");
    }

    @Test
    void aFieldTheSchemaDoesNotKnowIsRefused() throws IOException {
        write("demo-northfield.yml", demo.replaceFirst("  fictional: true", "  fictional: true\n  labellerNames: [x]"));

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class).hasMessageContaining("labellerNames");
    }

    @Test
    void aKeyThatDoesNotSayItsSplitIsRefused() throws IOException {
        write("demo-northfield.yml", demo.replaceFirst("(?m)^split: dev\n", ""));

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class).hasMessageContaining("must declare split");
    }

    @Test
    void aSpanWithAnImpossibleRangeIsRefusedAfterTheSchemaPasses() throws IOException {
        write("demo-northfield.yml", demo.replaceFirst("charStart: 187, charEnd: 251", "charStart: 251, charEnd: 187"));

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is inconsistent").hasMessageContaining("UT/UT-1 has a span with an impossible range");
    }

    @Test
    void aNumericRequirementWithoutItsNumericRuleIsRefused() throws IOException {
        write("demo-northfield.yml", demo.replaceFirst("(?m)^    numeric: .*\n", ""));

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("UT/UT-1 is numeric but has no numeric rule");
    }

    @Test
    void consistencyRulesNameWhatIsWrong() {
        var found = AnswerKey.Expected.EVIDENCE_FOUND;
        var missing = AnswerKey.Expected.EVIDENCE_MISSING;
        var standard = AnswerKey.Severity.STANDARD;
        var adjudicated = new AnswerKey.Requirement("R-5", "UT", "t", "x", RequirementType.SUBJECT, null, null, found, standard,
                List.of(span(DOC_A, 1, 0, 10)), null,
                new AnswerKey.Adjudication(List.of(new AnswerKey.Label("A", found), new AnswerKey.Label("Z", found)),
                        AnswerKey.Expected.AMBIGUOUS, "senior reviewer"), null, null);
        AnswerKey key = key(AnswerKey.Split.dev, false, true, List.of(
                requirement("UT", "R-1", RequirementType.SUBJECT, found, standard),
                requirement("UT", "R-2", RequirementType.SUBJECT, missing, standard, span(DOC_A, 1, 0, 10)),
                requirement("UT", "R-3", RequirementType.SUBJECT, found, standard, span("0".repeat(64), 1, 0, 10)),
                requirement("UT", "R-3", RequirementType.SUBJECT, found, standard, span(DOC_A, 1, 0, 10)),
                requirement("UT", "R-4", RequirementType.NUMERIC, found, standard, span(DOC_A, 1, 0, 10)),
                adjudicated));

        assertThat(key.problems()).containsExactly(
                "UT/R-1 is EVIDENCE_FOUND but accepts no evidence span",
                "UT/R-2 is EVIDENCE_MISSING but accepts an evidence span",
                "UT/R-3 has a span in a document that is not in the source bundle: " + "0".repeat(64),
                "UT/R-3 appears twice",
                "UT/R-5 is adjudicated to AMBIGUOUS but carries EVIDENCE_FOUND",
                "UT/R-5 is adjudicated but the labellers did not disagree",
                "UT/R-5 names labeller Z, who is not in the provenance");
    }

    @Test
    void aValidAdjudicationByTwoLabellersIsReadFromYaml() throws IOException {
        String adjudicated = demo
                .replaceFirst("(?m)^    - \\{ id: A,.*$", "    - { id: A, role: \"first labeller\", independent: true }\n    - { id: B, role: \"second labeller\", independent: true }")
                .replaceFirst("(?m)^    notes: \"Only COUN 650 covers addictions and it is an elective\\.\"$",
                        "$0\n    adjudication:\n      labels: [{ labeller: A, finding: AMBIGUOUS }, { labeller: B, finding: EVIDENCE_FOUND }]\n      final: AMBIGUOUS\n      adjudicator: \"senior reviewer\"");
        assertThat(adjudicated).contains("adjudication:");
        write("demo-northfield.yml", adjudicated);

        AnswerKey key = keys().dev().get(0).key();

        AnswerKey.Requirement ut8 = key.requirements().stream().filter(r -> r.key().equals("UT/UT-8")).findFirst().orElseThrow();
        assertThat(ut8.adjudication().finalLabel()).isEqualTo(AnswerKey.Expected.AMBIGUOUS);
        assertThat(ut8.adjudication().labels()).extracting(AnswerKey.Label::labeller).containsExactly("A", "B");
        assertThat(key.provenance().labellers()).extracting(AnswerKey.Labeller::independent).containsOnly(true);
    }

    @Test
    void aDevRunReadsNoHoldoutKeyNotEvenOneThatIsMalformed() throws IOException {
        write("held-out.yml", "split: holdout\nnothing: that is a key\n");
        lock(hash("held-out.yml") + "  held-out.yml");

        assertThat(keys().dev()).extracting(AnswerKeys.Loaded::id).containsExactly("demo-northfield");
    }

    @Test
    void aKeyNamedInTheLockIsNeverRunAsDevEvenIfItsSplitWasEditedToDev() throws IOException {
        write("held-out.yml", demo.replaceFirst("(?m)^split: dev", "split: holdout"));
        lock(hash("held-out.yml") + "  held-out.yml");
        write("held-out.yml", demo);

        assertThat(keys().dev()).extracting(AnswerKeys.Loaded::id).containsExactly("demo-northfield");
    }

    @Test
    void aHoldoutRunReadsOnlyHoldoutKeysWhoseHashMatchesTheLock() throws IOException {
        write("held-out.yml", demo.replaceFirst("(?m)^split: dev", "split: holdout"));
        lock("# frozen", "", hash("held-out.yml") + "  held-out.yml");

        List<AnswerKeys.Loaded> held = keys().holdout();

        assertThat(held).singleElement().satisfies(k -> {
            assertThat(k.id()).isEqualTo("held-out");
            assertThat(k.key().split()).isEqualTo(AnswerKey.Split.holdout);
            assertThat(k.sha256()).isEqualTo(hash("held-out.yml"));
        });
    }

    @Test
    void aHoldoutKeyThatChangedAfterItWasLockedIsRefused() throws IOException {
        write("held-out.yml", demo.replaceFirst("(?m)^split: dev", "split: holdout"));
        lock(hash("held-out.yml") + "  held-out.yml");
        write("held-out.yml", Files.readString(dir.resolve("keys").resolve("held-out.yml")).replace("COUN 605", "COUN 606"));

        assertThatThrownBy(() -> keys().holdout()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("held-out.yml differs from holdout.lock").hasMessageContaining("deliberate commit of its own");
    }

    @Test
    void aHoldoutKeyThatIsNotInTheLockIsRefused() throws IOException {
        write("held-out.yml", demo.replaceFirst("(?m)^split: dev", "split: holdout"));

        assertThatThrownBy(() -> keys().holdout()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("held-out.yml declares split holdout but is not in holdout.lock");
    }

    @Test
    void aLockLineForAMissingFileOrForADevKeyIsRefused() throws IOException {
        lock("a".repeat(64) + "  gone.yml", hash("demo-northfield.yml") + "  demo-northfield.yml");

        assertThatThrownBy(() -> keys().holdout()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("gone.yml, which does not exist")
                .hasMessageContaining("demo-northfield.yml is in holdout.lock but does not declare split holdout");
    }

    @Test
    void aMalformedOrRepeatedLockLineIsRefused() throws IOException {
        lock("not a hash  held-out.yml");
        assertThatThrownBy(() -> keys().holdout()).isInstanceOf(IllegalStateException.class).hasMessageContaining("not '<sha256>  <key file>'");

        lock("a".repeat(64) + "  held-out.yml", "b".repeat(64) + "  held-out.yml");
        assertThatThrownBy(() -> keys().holdout()).isInstanceOf(IllegalStateException.class).hasMessageContaining("names held-out.yml twice");
    }

    @Test
    void withNoHoldoutKeyAndNoLockTheHoldoutIsEmpty() {
        assertThat(keys().holdout()).isEmpty();
    }

    @Test
    void theShippedLockNamesNoKeyBecauseTheRepositoryHoldsNoHeldOutKey() {
        assertThat(new AnswerKeys(JSON, EVAL).holdout()).isEmpty();
    }

    @Test
    void theShippedSafeguardsKeyReadsAsScenariosAndAStepTheLabDoesNotKnowIsRefused() throws IOException {
        String safeguards = Files.readString(EVAL.resolve("keys").resolve("safeguards.yml"));
        write("safeguards.yml", safeguards);

        AnswerKey key = keys().dev().get(1).key();

        assertThat(key.requirements()).isEmpty();
        assertThat(key.scenarios()).hasSize(11);
        assertThat(key.allRequirements()).hasSize(25);
        AnswerKey.Scenario repealed = key.scenarios().get(9);
        assertThat(repealed.steps()).extracting(AnswerKey.Step::step).containsExactly(AnswerKey.StepKind.assess, AnswerKey.StepKind.sign,
                AnswerKey.StepKind.repeal, AnswerKey.StepKind.assess);
        AnswerKey.Scenario range = key.scenarios().get(8);
        assertThat(range.steps()).extracting(AnswerKey.Step::step).containsExactly(AnswerKey.StepKind.catalog, AnswerKey.StepKind.assess);
        assertThat(range.steps().get(0).text()).startsWith("SYNTHETIC FIXTURE").contains("Total credits: 60-63");
        assertThat(range.steps().get(1).asOf()).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(key.scenarios().get(6).licenseType()).isEqualTo("Fictional counselor license (proposed rules only)");
        assertThat(key.scenarios().get(7).steps().get(0).anticipated()).as("the proposal that names a day it may become effective")
                .isEqualTo(LocalDate.of(2026, 7, 1));
        AnswerKey.Scenario scoped = key.scenarios().get(10);
        assertThat(scoped.id()).isEqualTo("post-degree-clause-as-program-evidence");
        assertThat(scoped.steps().get(0).label()).as("the rule the scripted model extracts under its own label").contains("conditions after the degree");
        assertThat(scoped.requirements()).filteredOn(r -> r.scope() != null && r.scope() != RequirementScope.PROGRAM_EDUCATION)
                .extracting(AnswerKey.Requirement::ref, AnswerKey.Requirement::scope, AnswerKey.Requirement::expected)
                .containsExactly(tuple("UT-10", RequirementScope.POST_DEGREE, AnswerKey.Expected.NOT_APPLICABLE),
                        tuple("UT-11", RequirementScope.POST_DEGREE, AnswerKey.Expected.NOT_APPLICABLE),
                        tuple("UT-12", RequirementScope.APPLICANT_CONDITION, AnswerKey.Expected.NOT_APPLICABLE));
        assertThat(key.problems()).isEmpty();
        write("safeguards.yml", safeguards.replaceFirst("step: withdraw", "step: delete"));
        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("safeguards.yml does not match keys/schema.json").hasMessageContaining("step");
    }

    @Test
    void aKeyThatLabelsNeitherRequirementsNorScenariosIsRefused() throws IOException {
        write("demo-northfield.yml", demo.substring(0, demo.indexOf("\nrequirements:")) + "\n");

        assertThatThrownBy(() -> keys().dev()).isInstanceOf(IllegalStateException.class).hasMessageContaining("does not match keys/schema.json");
    }

    @Test
    void scenarioConsistencyRulesNameWhatIsWrong() {
        var missing = AnswerKey.Expected.EVIDENCE_MISSING;
        var standard = AnswerKey.Severity.STANDARD;
        var asked = requirement("UT", "R-1", RequirementType.SUBJECT, missing, standard);
        var askedDifferently = new AnswerKey.Requirement("R-1", "UT", "title R-1", "another text", RequirementType.SUBJECT, null, List.of(), missing,
                standard, List.of(), null, null, null, null);
        var incomplete = List.of(
                new AnswerKey.Step(AnswerKey.StepKind.withdraw, null, null, null, null, null, null, null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.accept, null, null, null, null, null, null, null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.catalog, null, null, null, null, null, "page.txt", null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.proposeRule, null, null, null, null, null, null, null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.supersede, null, null, null, null, null, null, null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.sign, null, null, null, null, null, null, null, null, null, null),
                new AnswerKey.Step(AnswerKey.StepKind.repeal, null, null, null, null, null, null, null, null, null, null));
        AnswerKey base = key(AnswerKey.Split.dev, true, false, List.of());
        AnswerKey key = new AnswerKey(base.split(), base.provenance(), List.of(), List.of(
                new AnswerKey.Scenario("one", "t", List.of(), null, incomplete, List.of(asked)),
                new AnswerKey.Scenario("one", "t", List.of("UT"), null, List.of(), List.of(askedDifferently)),
                new AnswerKey.Scenario("two", "t", List.of("UT"), null, List.of(), List.of())));

        assertThat(key.problems()).containsExactly(
                "scenario one: names no target state",
                "scenario one: a withdraw step names no course and no document",
                "scenario one: a accept step needs a state",
                "scenario one: an accept step needs the ref of the requirement",
                "scenario one: a catalog step needs a file name and its text",
                "scenario one: a proposeRule step needs a state",
                "scenario one: a proposeRule step needs a legal status",
                "scenario one: a supersede step needs a state",
                "scenario one: a sign step needs a state",
                "scenario one: a repeal step needs a state",
                "scenario one: the id appears twice",
                "scenario one: UT/R-1 asks something else than it does elsewhere in the key (text, type or numeric rule)",
                "scenario two: labels no requirement");
        assertThat(new AnswerKey(base.split(), base.provenance(), List.of(), List.of()).problems()).containsExactly("the key labels no requirement");
    }

    @Test
    void aRequirementThatIsNotAssessedNeedsItsCitationAndCanOnlyBeLabelledNotApplicable() {
        var base = requirement("UT", "R-1", RequirementType.SUBJECT, AnswerKey.Expected.NOT_APPLICABLE, AnswerKey.Severity.STANDARD);
        var withoutCitation = scoped(base, "R-1", AnswerKey.Expected.NOT_APPLICABLE, RequirementScope.POST_DEGREE, null);
        var labelledFound = scoped(base, "R-2", AnswerKey.Expected.EVIDENCE_MISSING, RequirementScope.APPLICANT_CONDITION, "Section 4");
        var fine = scoped(base, "R-3", AnswerKey.Expected.NOT_APPLICABLE, RequirementScope.POST_DEGREE, "Section 2");
        AnswerKey key = new AnswerKey(AnswerKey.Split.dev, key(AnswerKey.Split.dev, true, false, List.of()).provenance(),
                List.of(withoutCitation, labelledFound, fine));

        assertThat(key.problems()).containsExactly(
                "UT/R-1 has a scope but no citation for it",
                "UT/R-2 is APPLICANT_CONDITION, which the system does not assess, so its label can only be NOT_APPLICABLE");
    }

    private static AnswerKey.Requirement scoped(AnswerKey.Requirement r, String ref, AnswerKey.Expected expected, RequirementScope scope,
                                                String basis) {
        return new AnswerKey.Requirement(ref, r.jurisdiction(), r.title(), r.text(), r.type(), r.numeric(), r.searchTerms(), expected,
                r.severity(), r.spans(), r.notes(), r.adjudication(), scope, basis);
    }

    @Test
    void theApprovedListOfAKeyHoldsEachRequirementOnceWhateverNumberOfScenariosLabelIt() {
        var asked = requirement("UT", "R-1", RequirementType.SUBJECT, AnswerKey.Expected.EVIDENCE_MISSING, AnswerKey.Severity.STANDARD);
        var other = requirement("UT", "R-2", RequirementType.SUBJECT, AnswerKey.Expected.EVIDENCE_MISSING, AnswerKey.Severity.STANDARD);
        AnswerKey base = key(AnswerKey.Split.dev, true, false, List.of());
        AnswerKey key = new AnswerKey(base.split(), base.provenance(), List.of(asked), List.of(
                new AnswerKey.Scenario("one", "t", List.of("UT"), null, List.of(), List.of(asked, other)),
                new AnswerKey.Scenario("two", "t", List.of("UT"), null, List.of(), List.of(asked))));

        assertThat(key.allRequirements()).hasSize(4);
        assertThat(key.requirementList("UT", JSON).get("requirements")).extracting(r -> r.get("ref").asString()).containsExactly("R-1", "R-2");
    }
}
