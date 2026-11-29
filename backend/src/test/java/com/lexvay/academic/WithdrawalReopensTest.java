package com.lexvay.academic;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.change.ChangeService;
import com.lexvay.change.WithdrawnRecord;
import com.lexvay.common.CountingDataSource;
import com.lexvay.common.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;

/**
 * A withdrawn course or document reopens the signed determinations whose accepted evidence cites it (AC-2d): one change event
 * for the sync and program, an audit entry for the event and for each determination, and a re-run that assesses the program
 * again without the withdrawn record. What no mapping cites reopens nothing.
 */
@Import(CountingDataSource.Config.class)
class WithdrawalReopensTest extends AbstractExportedProgramTest {

    static final String SYLLABUS_660 = "Fictional syllabus COUN 660. This seminar examines addictions and substance use disorders in depth, "
            + "and professional ethics and legal standards for counselors.";
    static final String ADDICTIONS_660 = "examines addictions and substance use disorders in depth";
    static final String ETHICS_660 = "professional ethics and legal standards for counselors";

    @Autowired ChangeService changes;
    @Autowired DataSource dataSource;

    /** An exported program with a state, assessed, both findings accepted and "meets" signed. */
    private UUID signedProgram() {
        UUID program = exportedProgram();
        addState(program);
        assess(program, "UT-1");
        signAcceptedAssessment(program);
        return program;
    }

    private JsonNode events() {
        return fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange());
    }

    private List<JsonNode> withdrawalEvents() {
        List<JsonNode> found = new ArrayList<>();
        events().forEach(event -> {
            if (event.get("kind").asString().equals("WITHDRAWAL")) {
                found.add(event);
            }
        });
        return found;
    }

    private String statusOfDeterminations(UUID program) {
        return determinations(program).get(0).get("status").asString();
    }

    @Test
    void aWithdrawnDocumentASignedFindingCitesReopensTheDeterminationWithOneEventAndTheAuditEntries() {
        UUID program = signedProgram();
        UUID determination = UUID.fromString(determinations(program).get(0).get("id").asString());

        withdraw("D2");

        assertThat(statusOfDeterminations(program)).isEqualTo("REOPENED");
        assertThat(withdrawalEvents()).hasSize(1);
        JsonNode event = withdrawalEvents().get(0);
        UUID eventId = UUID.fromString(event.get("id").asString());
        assertThat(event.get("status").asString()).isEqualTo("OPEN");
        assertThat(event.get("exportId").asString()).isEqualTo("export-2");
        assertThat(event.get("programId").asString()).isEqualTo(program.toString());
        assertThat(event.get("programName").asString()).isEqualTo("Fictional counseling program");
        assertThat(event.get("oldId").asString()).isEqualTo(program.toString());
        assertThat(event.get("newId").asString()).isEqualTo(program.toString());
        assertThat(event.get("withdrawnRecords").asString()).isEqualTo("coun650.txt");
        assertThat(event.get("reopenedDeterminationIds")).extracting(JsonNode::asString).containsExactly(determination.toString());

        UUID syncId = inTenant(() -> jdbc.sql("SELECT id FROM academic_sync WHERE export_id = 'export-2'").query(UUID.class).single());
        assertThat(inTenant(() -> jdbc.sql("SELECT academic_sync_id FROM change_event WHERE id = :id").param("id", eventId)
                .query(UUID.class).single())).as("the event names the sync that wrote the tombstone").isEqualTo(syncId);
        assertThat(withdrawnIds(eventId)).containsExactly("D2");

        var created = inTenant(() -> audit.forEntity(eventId));
        assertThat(created).hasSize(1);
        assertThat(created.get(0).action()).isEqualTo("CHANGE_EVENT_CREATED");
        assertThat(created.get(0).userId()).as("a sync is the system").isNull();
        assertThat(created.get(0).detail()).containsEntry("kind", "WITHDRAWAL").containsEntry("exportId", "export-2")
                .containsEntry("syncId", syncId.toString()).containsEntry("programId", program.toString())
                .containsEntry("withdrawnIds", List.of("D2")).containsEntry("reopenedDeterminations", 1);
        var reopened = inTenant(() -> audit.forEntity(determination)).stream().filter(e -> e.action().equals("DETERMINATION_REOPENED")).toList();
        assertThat(reopened).singleElement().satisfies(e -> {
            assertThat(e.userId()).isNull();
            assertThat(e.detail()).containsEntry("changeEventId", eventId.toString()).containsEntry("reason", "Withdrawn by the academic export export-2");
        });
    }

    @Test
    void aWithdrawnCourseWhoseDocumentIsCitedReopensTheDeterminationToo() {
        UUID program = signedProgram();
        inTenant(() -> jdbc.sql("INSERT INTO course_version (tenant_id, course_id, catalog_year, required) VALUES (:tenant, :course, '2027-28', true)")
                .param("tenant", t.tenantId()).param("course", idOf("course", "code", "COUN 650")).update());

        withdraw("C2");

        assertThat(statusOfDeterminations(program)).isEqualTo("REOPENED");
        assertThat(withdrawalEvents()).hasSize(1);
        assertThat(withdrawalEvents().get(0).get("withdrawnRecords").asString()).isEqualTo("COUN 650");
        assertThat(withdrawnIds(UUID.fromString(withdrawalEvents().get(0).get("id").asString()))).containsExactly("C2");
    }

    /** The institution gives COUN 650's syllabus a second version, which says nothing relevant; the first version stays beside it. */
    private void bringInANewerVersionOfTheSyllabusOfCoun650() {
        export.clear().exportId("export-v2").generatedAt("2026-12-01T01:00:00Z").mode("DELTA")
                .document("D2", 2, "docs/coun650-v2.txt", "SYLLABUS", "course", "C2", "Fictional revised syllabus for COUN 650 about scheduling only.").write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(count("external_ref", "external_id = 'D2'")).as("two rows of the one record").isEqualTo(2);
    }

    @Test
    void aWithdrawalWithdrawsEveryVersionSoADeterminationCitingAnOlderOneIsReopened() {
        UUID program = signedProgram();
        bringInANewerVersionOfTheSyllabusOfCoun650();

        withdraw("D2");

        assertThat(count("academic_tombstone", "external_id = 'D2'")).as("the tombstone names the newest row only").isEqualTo(1);
        assertThat(statusOfDeterminations(program)).isEqualTo("REOPENED");
        assertThat(withdrawalEvents()).hasSize(1);
        assertThat(withdrawnIds(UUID.fromString(withdrawalEvents().get(0).get("id").asString()))).containsExactly("D2");
    }

    @Test
    void anOlderVersionOfAWithdrawnDocumentIsNotSearchedForANewAssessment() {
        UUID program = exportedProgram();
        addState(program);
        assertThat(assess(program, "UT-1").get("finding").asString()).isEqualTo("EVIDENCE_FOUND");
        bringInANewerVersionOfTheSyllabusOfCoun650();

        withdraw("D2");
        JsonNode mapping = assess(program, "UT-1");

        assertThat(mapping.get("finding").asString()).isEqualTo("EVIDENCE_MISSING");
        assertThat(mapping.get("rationale").asString()).isEqualTo("No candidate passages found in the program's documents");
        JsonNode documents = fx.read(mvc.get().uri("/api/v1/programs/" + program + "/documents").with(user(t.admin())).exchange());
        assertThat(documents).extracting(d -> d.get("filename").asString() + ":" + !d.get("withdrawn").isNull())
                .contains("coun650.txt:true", "coun650-v2.txt:true", "coun605.txt:false");
    }

    @Test
    void whatNoAcceptedMappingCitesReopensNothing() {
        UUID program = signedProgram();
        export.clear().exportId("export-add").generatedAt("2026-12-01T01:00:00Z").mode("DELTA")
                .document("D3", 1, "docs/coun655.txt", "SYLLABUS", "course", "C3", "Fictional elective syllabus that no finding cites.").write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");

        withdraw("C3", "C4", "D3");

        assertThat(statusOfDeterminations(program)).isEqualTo("SIGNED");
        assertThat(events()).isEmpty();
        assertThat(count("academic_tombstone")).as("the withdrawals are recorded all the same").isEqualTo(3);
    }

    @Test
    void aConfirmedGapIsNotAcceptedEvidenceSoItsDocumentReopensNothing() {
        UUID program = exportedProgram();
        addState(program);
        assess(program, "UT-1");
        review("UT-1", "GAP_CONFIRMED", "The syllabus does not cover addictions in the depth the rule asks for.");
        review("UT-2", "ACCEPTED", null);
        sign(program, "DOES_NOT_MEET");

        withdraw("D2");
        assertThat(statusOfDeterminations(program)).as("D2 backs the finding a person did not accept").isEqualTo("SIGNED");
        assertThat(events()).isEmpty();

        withdraw("D1");
        assertThat(statusOfDeterminations(program)).as("D1 backs the accepted one").isEqualTo("REOPENED");
        assertThat(withdrawalEvents()).hasSize(1);
        assertThat(withdrawalEvents().get(0).get("withdrawnRecords").asString()).isEqualTo("coun605.txt");
    }

    @Test
    void twoWithdrawalsInOneSyncGiveOneEventThatNamesBoth() {
        UUID program = signedProgram();

        withdraw("C2", "D1");

        assertThat(withdrawalEvents()).hasSize(1);
        JsonNode event = withdrawalEvents().get(0);
        assertThat(withdrawnIds(UUID.fromString(event.get("id").asString()))).containsExactly("C2", "D1");
        assertThat(event.get("withdrawnRecords").asString()).contains("COUN 650").contains("coun605.txt");
        assertThat(event.get("reopenedDeterminationIds")).as("one determination cites both").hasSize(1);
        assertThat(statusOfDeterminations(program)).isEqualTo("REOPENED");
        var created = inTenant(() -> audit.forEntity(UUID.fromString(event.get("id").asString())));
        assertThat(created.get(0).detail()).containsEntry("reopenedDeterminations", 1);
    }

    @Test
    void eachProgramThatLosesEvidenceInASyncGetsItsOwnEvent() {
        UUID first = signedProgram();
        export.clear().exportId("export-add").generatedAt("2026-12-01T01:00:00Z").mode("DELTA")
                .program("P2", "Second fictional program", AssessmentFixtures.LICENSE)
                .course("C5", "P2", "COUN 660", "2026-27", "3", true)
                .document("D5", 1, "docs/coun660.txt", "SYLLABUS", "course", "C5", SYLLABUS_660).write();
        assertThat(sync(sourceId).get("status").asString()).isEqualTo("COMPLETED");
        UUID second = idOf("program", "name", "Second fictional program");
        addState(second);
        UUID syllabus = idOf("document", "filename", "coun660.txt");
        fake.replaceScript("MATCH:UT-1", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, ADDICTIONS_660, "The seminar covers addictions."));
        fake.replaceScript("MATCH:UT-2", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1, ETHICS_660, "The seminar covers ethics."));
        lastAssessment = fx.runAssessment(t, second);
        review("UT-1", "ACCEPTED", null);
        review("UT-2", "ACCEPTED", null);
        sign(second, "MEETS");

        withdraw("C2", "C5");

        List<JsonNode> events = withdrawalEvents();
        assertThat(events).hasSize(2);
        assertThat(events).extracting(e -> e.get("programId").asString()).containsExactlyInAnyOrder(first.toString(), second.toString());
        assertThat(events).extracting(e -> e.get("withdrawnRecords").asString()).containsExactlyInAnyOrder("COUN 650", "COUN 660");
        assertThat(statusOfDeterminations(first)).isEqualTo("REOPENED");
        assertThat(statusOfDeterminations(second)).isEqualTo("REOPENED");
        assertThat(count("change_event", "kind = 'WITHDRAWAL' AND academic_sync_id = (SELECT id FROM academic_sync WHERE export_id = 'export-2')"))
                .as("both events name the one sync").isEqualTo(2);
    }

    @Test
    void assessingAgainHandlesTheEventAndALostDocumentLeavesTheRequirementWithoutEvidence() {
        UUID program = signedProgram();
        withdraw("D2");
        UUID eventId = UUID.fromString(withdrawalEvents().get(0).get("id").asString());

        var rerun = mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(rerun).hasStatus(202);
        runner.runPending();

        assertThat(withdrawalEvents().get(0).get("status").asString()).isEqualTo("HANDLED");
        JsonNode newest = fx.read(mvc.get().uri("/api/v1/programs/" + program + "/assessments").with(user(t.reviewer())).exchange()).get(0);
        assertThat(UUID.fromString(newest.get("id").asString())).isNotEqualTo(lastAssessment);
        JsonNode mapping = fx.mappingFor(fx.mappings(t, UUID.fromString(newest.get("id").asString()), "UT"), "UT-1");
        assertThat(mapping.get("finding").asString()).isEqualTo("EVIDENCE_MISSING");
        assertThat(mapping.get("decision").isNull()).as("nothing is carried: the new finding needs a decision").isTrue();
        assertThat(actions(eventId)).containsExactlyInAnyOrder("CHANGE_EVENT_CREATED", "CHANGE_RERUN_REQUESTED");
        assertThat(inTenant(() -> audit.forEntity(eventId))).filteredOn(e -> e.action().equals("CHANGE_RERUN_REQUESTED")).singleElement()
                .satisfies(e -> assertThat(e.detail()).containsEntry("kind", "WITHDRAWAL"));
        assertThat(mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange()).hasStatus(409);
        assertThat(statusOfDeterminations(program)).as("what was signed stays reopened until a new determination is signed").isEqualTo("REOPENED");
    }

    @Test
    void assessingAgainAfterAWithdrawnCourseDowngradesWhatItCited() {
        UUID program = signedProgram();
        withdraw("C2");
        UUID eventId = UUID.fromString(withdrawalEvents().get(0).get("id").asString());

        assertThat(mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange()).hasStatus(202);
        runner.runPending();

        JsonNode newest = fx.read(mvc.get().uri("/api/v1/programs/" + program + "/assessments").with(user(t.reviewer())).exchange()).get(0);
        JsonNode mapping = fx.mappingFor(fx.mappings(t, UUID.fromString(newest.get("id").asString()), "UT"), "UT-1");
        assertThat(mapping.get("finding").asString()).isEqualTo("AMBIGUOUS");
        assertThat(mapping.get("rationale").asString()).contains("Downgraded to ambiguous: Cites COUN 650, withdrawn by export export-2.");
        assertThat(withdrawalEvents().get(0).get("status").asString()).isEqualTo("HANDLED");
    }

    @Test
    void aSyncThatWithdrawsNothingACourseOrDocumentCitesMakesNoStatementAndOneWithNoSignedDeterminationMakesOne() {
        exportedProgram();
        CountingDataSource counter = (CountingDataSource) dataSource;
        UUID syncId = inTenant(() -> jdbc.sql("SELECT id FROM academic_sync").query(UUID.class).single());
        List<WithdrawnRecord> withdrawn = List.of(
                new WithdrawnRecord(WithdrawnRecord.Kind.COURSE, "C2"),
                new WithdrawnRecord(WithdrawnRecord.Kind.DOCUMENT, "D1"),
                new WithdrawnRecord(WithdrawnRecord.Kind.COURSE, "C4"));
        long oneStatement = inTenant(() -> {
            long start = counter.statements();
            jdbc.sql("SELECT 1").query(Long.class).single();
            return counter.statements() - start;
        });

        long none = inTenant(() -> {
            long start = counter.statements();
            changes.onWithdrawn(syncId, "export-2", List.of());
            return counter.statements() - start;
        });
        long some = inTenant(() -> {
            long start = counter.statements();
            changes.onWithdrawn(syncId, "export-2", withdrawn);
            return counter.statements() - start;
        });

        assertThat(none).as("a sync that withdrew no course or document").isZero();
        assertThat(some).as("any number of withdrawn records, none cited by a signed determination: one statement").isEqualTo(oneStatement);
    }

    @Test
    void anotherTenantSeesNoWithdrawalEventAndTheEventCannotBeChanged() {
        signedProgram();
        withdraw("D2");
        UUID eventId = UUID.fromString(withdrawalEvents().get(0).get("id").asString());
        var other = tenants.create("other");

        var theirs = fx.read(mvc.get().uri("/api/v1/change-events").with(user(other.reviewer())).exchange());
        assertThat(theirs).isEmpty();
        long visible = TenantContext.runAs(other.tenantId(), () -> jdbc.sql("SELECT count(*) FROM change_event WHERE kind = 'WITHDRAWAL'")
                .query(Long.class).single());
        assertThat(visible).isZero();

        for (String sql : List.of("UPDATE change_event SET withdrawn_ids = ARRAY['X'] WHERE id = :id", "UPDATE change_event SET export_id = 'y' WHERE id = :id",
                "DELETE FROM change_event WHERE id = :id")) {
            assertThatThrownBy(() -> inTenant(() -> jdbc.sql(sql).param("id", eventId).update())).as(sql).isInstanceOf(DataAccessException.class);
        }
        assertThat(inTenant(() -> jdbc.sql("UPDATE change_event SET status = 'HANDLED' WHERE id = :id").param("id", eventId).update()))
                .as("only the status changes").isEqualTo(1);
    }

    @Test
    void aWithdrawalEventNeedsItsExportItsSyncAndItsIdsAndNoOtherKindHasThem() {
        signedProgram();
        withdraw("D2");
        UUID syncId = inTenant(() -> jdbc.sql("SELECT id FROM academic_sync WHERE export_id = 'export-2'").query(UUID.class).single());

        assertThatThrownBy(() -> insertEvent("WITHDRAWAL", null, null, null)).hasMessageContaining("change_event_withdrawal_matches_kind");
        assertThatThrownBy(() -> insertEvent("COURSE_VERSION", "export-2", syncId, "{D2}")).hasMessageContaining("change_event_withdrawal_matches_kind");
        assertThatThrownBy(() -> insertEvent("WITHDRAWAL", "export-2", null, "{D2}")).hasMessageContaining("change_event_withdrawal_is_whole");
        assertThatThrownBy(() -> insertEvent("WITHDRAWAL", "export-2", syncId, null)).hasMessageContaining("change_event_withdrawal_is_whole");
        assertThatThrownBy(() -> insertEvent("WITHDRAWAL", "export-2", syncId, "{}")).hasMessageContaining("withdrawn_ids_check");
        assertThat(insertEvent("WITHDRAWAL", "export-2", syncId, "{D2}")).isEqualTo(1);
    }

    private int insertEvent(String kind, String exportId, UUID syncId, String withdrawnIds) {
        return inTenant(() -> jdbc.sql("INSERT INTO change_event (tenant_id, kind, old_id, new_id, export_id, academic_sync_id, withdrawn_ids) "
                        + "VALUES (:tenant, :kind, gen_random_uuid(), gen_random_uuid(), :export, :sync, CAST(:ids AS text[]))")
                .param("tenant", t.tenantId()).param("kind", kind).param("export", exportId).param("sync", syncId)
                .param("ids", withdrawnIds).update());
    }

    private List<String> withdrawnIds(UUID eventId) {
        return inTenant(() -> jdbc.sql("SELECT unnest(withdrawn_ids) FROM change_event WHERE id = :id ORDER BY 1").param("id", eventId)
                .query(String.class).list());
    }
}
