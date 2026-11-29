package com.lexvay.change;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.audit.AuditRepository;
import com.lexvay.common.CountingDataSource;
import com.lexvay.common.TenantContext;
import com.lexvay.review.ReviewFixtures;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * LAW-7: recording a status that puts a cited rule version out of force reopens the signed determinations that name it, in the
 * same transaction, with one RULE_STATUS event for the status row, the audit entries, and a register that no longer says the
 * determination stands (D-816 to D-818, D-820 to D-822). A status that leaves the version in force reopens nothing.
 */
@Import(CountingDataSource.Config.class)
class RuleStatusReopensTest extends AbstractAssessmentTest {

    private static final String BASIS = "Fictional Bulletin notice, section 3";

    @Autowired JdbcClient jdbc;
    @Autowired AuditRepository audit;
    @Autowired DataSource dataSource;

    private ReviewFixtures.Scenario scenario;
    private UUID determinationId;

    /** California and Utah assessed, every finding decided, and California signed "meets". */
    private void signedCalifornia(String suffix) {
        var reviews = new ReviewFixtures(mvc, json, fx);
        scenario = reviews.californiaScenario(t, suffix);
        reviews.decideAll(t, scenario);
        determinationId = UUID.fromString(fx.read(reviews.sign(t.signer(), scenario.programId(), "CA", "MEETS")).get("id").asString());
    }

    private <T> T inTenant(Supplier<T> action) {
        return TenantContext.runAs(t.tenantId(), action);
    }

    private MvcTestResult recordStatus(UUID ruleVersionId, Map<String, Object> body) throws Exception {
        return mvc.post().uri("/api/v1/rule-versions/" + ruleVersionId + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    private static Map<String, Object> position(String status, String effectiveTo) {
        return effectiveTo == null ? Map.of("legalStatus", status, "effectiveFrom", "2026-01-01", "datesBasis", BASIS)
                : Map.of("legalStatus", status, "effectiveFrom", "2026-01-01", "effectiveTo", effectiveTo, "datesBasis", BASIS);
    }

    private List<JsonNode> ruleStatusEvents() {
        List<JsonNode> found = new ArrayList<>();
        fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange()).forEach(event -> {
            if (event.get("kind").asString().equals("RULE_STATUS")) {
                found.add(event);
            }
        });
        return found;
    }

    private Map<String, Object> determinationRow(UUID id) {
        return inTenant(() -> jdbc.sql("SELECT status, outcome, rule_version_id, versions_hash, signed_by, signed_at FROM determination WHERE id = :id")
                .param("id", id).query().singleRow());
    }

    private String statusOfDetermination() {
        return (String) determinationRow(determinationId).get("status");
    }

    private JsonNode registerRows(boolean current) {
        return fx.read(mvc.get().uri("/api/v1/determinations/register?current=" + current).with(user(t.reviewer())).exchange());
    }

    @Test
    void repealedReopensTheDeterminationInTheSameTransactionAuditedWithTheStatusRow() throws Exception {
        signedCalifornia("repealed");
        var signed = determinationRow(determinationId);
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        assertThat(recordStatus(scenario.ruleVersionId(), position("REPEALED", null))).hasStatus(200);

        assertThat(statusOfDetermination()).isEqualTo("REOPENED");
        var reopened = determinationRow(determinationId);
        signed.forEach((column, value) -> {
            if (!column.equals("status")) {
                assertThat(reopened.get(column)).as("the signed record keeps its " + column + " (rule 6)").isEqualTo(value);
            }
        });
        assertThat(ruleStatusEvents()).hasSize(1);
        JsonNode event = ruleStatusEvents().get(0);
        UUID eventId = UUID.fromString(event.get("id").asString());
        assertThat(event.get("status").asString()).isEqualTo("OPEN");
        assertThat(event.get("ruleStatus").asString()).isEqualTo("REPEALED");
        assertThat(event.get("ruleStatusOn").asString()).isEqualTo(today.toString());
        assertThat(event.get("oldId").asString()).isEqualTo(scenario.ruleVersionId().toString());
        assertThat(event.get("newId").asString()).isEqualTo(scenario.ruleVersionId().toString());
        assertThat(event.get("jurisdiction").asString()).isEqualTo("CA");
        assertThat(event.get("oldLabel").asString()).isEqualTo("Demo rule set California repealed");
        assertThat(event.get("reopenedDeterminationIds")).extracting(JsonNode::asString).containsExactly(determinationId.toString());

        UUID statusRow = inTenant(() -> jdbc.sql("SELECT id FROM rule_version_status WHERE rule_version_id = :id AND legal_status = 'REPEALED'")
                .param("id", scenario.ruleVersionId()).query(UUID.class).single());
        assertThat(inTenant(() -> jdbc.sql("SELECT rule_version_status_id FROM change_event WHERE id = :id").param("id", eventId)
                .query(UUID.class).single())).as("the event names the status row").isEqualTo(statusRow);

        var created = inTenant(() -> audit.forEntity(eventId));
        assertThat(created).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo("CHANGE_EVENT_CREATED");
            assertThat(e.userId()).isEqualTo(t.reviewer().id());
            assertThat(e.detail()).containsEntry("kind", "RULE_STATUS").containsEntry("ruleStatus", "REPEALED")
                    .containsEntry("ruleStatusOn", today.toString()).containsEntry("ruleVersionStatusId", statusRow.toString())
                    .containsEntry("reopenedDeterminations", 1).containsEntry("staleMappings", 0);
        });
        var reopenedEntries = inTenant(() -> audit.forEntity(determinationId)).stream().filter(e -> e.action().equals("DETERMINATION_REOPENED")).toList();
        assertThat(reopenedEntries).singleElement().satisfies(e -> {
            assertThat(e.userId()).isEqualTo(t.reviewer().id());
            assertThat(e.detail()).containsEntry("changeEventId", eventId.toString())
                    .containsEntry("reason", "Law cited is no longer in force: Demo rule set California repealed, REPEALED on " + today);
        });

        // One transaction: the status row, the event and every audit entry carry the one transaction timestamp.
        var recorded = inTenant(() -> audit.forEntity(scenario.ruleVersionId())).stream().filter(e -> e.action().equals("RULE_STATUS_RECORDED")).toList();
        assertThat(recorded).hasSize(1);
        assertThat(created.get(0).createdAt()).isEqualTo(recorded.get(0).createdAt()).isEqualTo(reopenedEntries.get(0).createdAt());
        assertThat(inTenant(() -> jdbc.sql("SELECT (SELECT recorded_at FROM rule_version_status WHERE id = :status) = created_at FROM change_event WHERE id = :id")
                .param("status", statusRow).param("id", eventId).query(Boolean.class).single())).isTrue();
    }

    @Test
    void theRegisterMovesTheDeterminationOutOfDeterminedToMeetAndSaysWhy() throws Exception {
        signedCalifornia("register");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        assertThat(fx.read(mvc.get().uri("/api/v1/programs/" + scenario.programId() + "/determination-lists").with(user(t.reviewer())).exchange())
                .get("determinedToMeet")).hasSize(1);

        assertThat(recordStatus(scenario.ruleVersionId(), position("REPEALED", null))).hasStatus(200);

        assertThat(registerRows(true)).as("no longer a current signature").isEmpty();
        JsonNode row = registerRows(false).get(0);
        assertThat(row.get("status").asString()).isEqualTo("REOPENED");
        assertThat(row.get("outcome").asString()).as("the signed outcome is shown as signed").isEqualTo("MEETS");
        assertThat(row.get("ruleNoLongerInForce").get("status").asString()).isEqualTo("REPEALED");
        assertThat(row.get("ruleNoLongerInForce").get("on").asString()).isEqualTo(today.toString());
        var lists = fx.read(mvc.get().uri("/api/v1/programs/" + scenario.programId() + "/determination-lists").with(user(t.reviewer())).exchange());
        assertThat(lists.get("determinedToMeet")).isEmpty();
        JsonNode california = null;
        for (JsonNode entry : lists.get("noDeterminationMade")) {
            if (entry.get("jurisdictionCode").asString().equals("CA")) {
                california = entry;
            }
        }
        assertThat(california).isNotNull();
        assertThat(california.get("reason").asString()).isEqualTo("NO_CURRENT_SIGNATURE");
        assertThat(california.get("reopenedDeterminationId").asString()).isEqualTo(determinationId.toString());
        assertThat(california.get("ruleNoLongerInForce").get("status").asString()).isEqualTo("REPEALED");
    }

    @Test
    void theRegisterCsvSaysWhyForEveryReopenedRowThatHasARuleCauseAndNothingForTheOthers() throws Exception {
        signedCalifornia("csv");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        assertThat(recordStatus(scenario.ruleVersionId(), position("REPEALED", null))).hasStatus(200);

        var csv = mvc.get().uri("/api/v1/determinations/register.csv?current=false").with(user(t.reviewer())).exchange();

        String[] lines = new String(csv.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8).split("\r\n");
        assertThat(lines[1]).as("the header").endsWith(",\"Reopened because\"");
        assertThat(lines).filteredOn(l -> l.contains("\"Reopened\"")).singleElement(InstanceOfAssertFactories.STRING)
                .endsWith(",\"Law cited is no longer in force: Repealed on " + today + "\"");
    }

    @Test
    void aDeterminationReopenedForAnotherReasonCarriesNoRuleCause() throws Exception {
        signedCalifornia("other-cause");
        UUID courseId = inTenant(() -> jdbc.sql("SELECT course_id FROM course_version WHERE id = :id").param("id", scenario.course605Version())
                .query(UUID.class).single());
        assertThat(mvc.post().uri("/api/v1/courses/" + courseId + "/versions").with(user(t.contributor())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"catalogYear\":\"2027-28\",\"required\":true}").exchange()).hasStatus(201);

        assertThat(statusOfDetermination()).isEqualTo("REOPENED");
        assertThat(registerRows(false).get(0).get("ruleNoLongerInForce").isNull()).isTrue();
        var csv = mvc.get().uri("/api/v1/determinations/register.csv?current=false").with(user(t.reviewer())).exchange();
        assertThat(new String(csv.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"Reopened\"").doesNotContain("Law cited is no longer in force");
        assertThat(ruleStatusEvents()).isEmpty();
    }

    @Test
    void aSupersededRuleReopensAndTheRerunAssessesAgainstTheVersionThatReplacedIt() throws Exception {
        signedCalifornia("superseded");
        UUID replacement = fx.approvedRuleVersion(t, "CA", "Demo rule set California replacement", "Fictional CA replacement rule.",
                fx.requirements("CA", List.of(AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 60, "at least 60 semester hours"))));
        assertThat(statusOfDetermination()).as("a new version of its own reopens nothing").isEqualTo("SIGNED");

        assertThat(recordStatus(scenario.ruleVersionId(), position("SUPERSEDED", null))).hasStatus(200);

        assertThat(statusOfDetermination()).isEqualTo("REOPENED");
        assertThat(ruleStatusEvents()).hasSize(1);
        JsonNode event = ruleStatusEvents().get(0);
        assertThat(event.get("ruleStatus").asString()).isEqualTo("SUPERSEDED");

        var rerun = mvc.post().uri("/api/v1/change-events/" + event.get("id").asString() + "/rerun").with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(rerun).hasStatus(202);
        runner.runPending();

        UUID assessmentId = inTenant(() -> jdbc.sql("SELECT id FROM assessment WHERE program_id = :id ORDER BY created_at DESC, id DESC LIMIT 1")
                .param("id", scenario.programId()).query(UUID.class).single());
        assertThat(assessmentId).isNotEqualTo(scenario.assessmentId());
        assertThat(fx.assessment(t, assessmentId).get("status").asString()).isEqualTo("FINISHED");
        JsonNode mapping = fx.mappings(t, assessmentId, "CA").get(0);
        UUID usedVersion = inTenant(() -> jdbc.sql("SELECT rule_version_id FROM requirement WHERE id = :id")
                .param("id", UUID.fromString(mapping.get("requirement").get("id").asString())).query(UUID.class).single());
        assertThat(usedVersion).as("RG-1 selection by today's date picks the superseding version").isEqualTo(replacement);
        assertThat(ruleStatusEvents().get(0).get("status").asString()).isEqualTo("HANDLED");
        var requested = inTenant(() -> audit.forEntity(UUID.fromString(event.get("id").asString()))).stream()
                .filter(e -> e.action().equals("CHANGE_RERUN_REQUESTED")).toList();
        assertThat(requested).singleElement().satisfies(e -> assertThat(e.detail()).containsEntry("kind", "RULE_STATUS"));
        assertThat(determinationRow(determinationId).get("status")).as("the old determination is only reopened, never changed").isEqualTo("REOPENED");
    }

    @Test
    void whenNoRuleReplacesTheRepealedOneTheRerunSaysSoAndTheEventStaysOpen() throws Exception {
        signedCalifornia("no-replacement");
        assertThat(recordStatus(scenario.ruleVersionId(), position("REPEALED", null))).hasStatus(200);
        String eventId = ruleStatusEvents().get(0).get("id").asString();
        long assessments = inTenant(() -> jdbc.sql("SELECT count(*) FROM assessment").query(Long.class).single());

        var rerun = mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange();

        assertThat(rerun).hasStatus(409);
        assertThat(fx.read(rerun).get("detail").asString()).contains("No rule in force on " + LocalDate.now(ZoneOffset.UTC)).contains("in: CA");
        assertThat(ruleStatusEvents().get(0).get("status").asString()).isEqualTo("OPEN");
        assertThat(inTenant(() -> jdbc.sql("SELECT count(*) FROM assessment").query(Long.class).single())).as("nothing was started").isEqualTo(assessments);
    }

    @Test
    void aStatusRowThatKeepsTheRuleInForceReopensNothing() throws Exception {
        signedCalifornia("in-force");
        long reopenedEntries = inTenant(() -> jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'DETERMINATION_REOPENED'").query(Long.class).single());

        assertThat(recordStatus(scenario.ruleVersionId(), position("IN_FORCE", null))).hasStatus(200);
        assertThat(recordStatus(scenario.ruleVersionId(), position("IN_FORCE", "2099-01-01"))).hasStatus(200);
        assertThat(recordStatus(scenario.ruleVersionId(), position("FINAL_NOT_EFFECTIVE", "2099-01-01"))).hasStatus(200);

        assertThat(statusOfDetermination()).isEqualTo("SIGNED");
        assertThat(ruleStatusEvents()).isEmpty();
        assertThat(inTenant(() -> jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'DETERMINATION_REOPENED'").query(Long.class).single()))
                .isEqualTo(reopenedEntries);
    }

    @Test
    void anEndDateAlreadyReachedReopensLikeAStatusThatIsNotFinal() throws Exception {
        signedCalifornia("ended");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        assertThat(recordStatus(scenario.ruleVersionId(), position("IN_FORCE", today.toString()))).hasStatus(200);

        assertThat(statusOfDetermination()).as("the end date is exclusive: a rule that ends today is out of force today").isEqualTo("REOPENED");
        JsonNode event = ruleStatusEvents().get(0);
        assertThat(event.get("ruleStatus").asString()).isEqualTo("EXPIRED");
        assertThat(event.get("ruleStatusOn").asString()).isEqualTo(today.toString());
    }

    @Test
    void aVersionNoSignedDeterminationCitesMakesNoEvent() throws Exception {
        signedCalifornia("uncited");
        UUID uncited = uncitedVersion("TX", "Demo rule set Texas uncited");

        assertThat(recordStatus(uncited, position("REPEALED", null))).hasStatus(200);

        assertThat(ruleStatusEvents()).isEmpty();
        assertThat(statusOfDetermination()).isEqualTo("SIGNED");
    }

    @Test
    void recordingAStatusCostsNoStatementWhenItKeepsTheRuleInForceAndOneWhenItDoesNot() throws Exception {
        signedCalifornia("statements");
        UUID uncitedA = uncitedVersion("TX", "Demo rule set Texas A");
        UUID uncitedB = uncitedVersion("TX", "Demo rule set Texas B");
        UUID uncitedC = uncitedVersion("TX", "Demo rule set Texas C");
        assertThat(recordStatus(scenario.ruleVersionId(), position("IN_FORCE", null))).as("warm-up").hasStatus(200);

        long keepsInForceCited = statementsOf(() -> recordStatus(scenario.ruleVersionId(), position("IN_FORCE", "2099-01-01")));
        long keepsInForceUncited = statementsOf(() -> recordStatus(uncitedA, position("IN_FORCE", "2099-01-01")));
        long outOfForceUncitedOnce = statementsOf(() -> recordStatus(uncitedB, position("REPEALED", null)));
        long outOfForceUncitedAgain = statementsOf(() -> recordStatus(uncitedC, position("WITHDRAWN", null)));

        assertThat(keepsInForceCited).as("a status that keeps the rule in force asks nothing about who cites it").isEqualTo(keepsInForceUncited);
        assertThat(outOfForceUncitedOnce).as("out of force and nothing cited: the one statement that looks").isEqualTo(keepsInForceUncited + 1);
        assertThat(outOfForceUncitedAgain).as("whatever the status").isEqualTo(outOfForceUncitedOnce);
    }

    private UUID uncitedVersion(String jurisdiction, String label) {
        return fx.approvedRuleVersion(t, jurisdiction, label, "Fictional rule text of " + label + ".",
                fx.requirements(jurisdiction, List.of(AssessmentFixtures.numeric("NUMERIC", "TOTAL_CREDITS", ">=", 60, "at least 60 semester hours"))));
    }

    private long statementsOf(ThrowingRequest request) throws Exception {
        CountingDataSource counter = (CountingDataSource) dataSource;
        long start = counter.statements();
        assertThat(request.run()).hasStatus(200);
        return counter.statements() - start;
    }

    private interface ThrowingRequest {
        MvcTestResult run() throws Exception;
    }
}
