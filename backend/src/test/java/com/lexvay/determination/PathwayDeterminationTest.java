package com.lexvay.determination;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.audit.AuditRepository;
import com.lexvay.common.TenantContext;
import com.lexvay.document.FileType;
import com.lexvay.document.NoOcrEngine;
import com.lexvay.document.TextExtractor;
import com.lexvay.review.ReviewFixtures;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * AC-1b (product rule 6): an assessment records the pathway groups it was evaluated against, signing refuses when they
 * have changed and snapshots them into the hash, and a group that is added or retired reopens what was signed.
 */
class PathwayDeterminationTest extends AbstractAssessmentTest {

    static final String CHANGED = "The pathway changed after this assessment ran; run it again";

    @Autowired JdbcClient jdbc;
    @Autowired AuditRepository audit;

    ReviewFixtures rf;
    ReviewFixtures.Scenario s;

    @BeforeEach
    void scenario() {
        rf = new ReviewFixtures(mvc, json, fx);
        s = rf.californiaScenario(t, "pathway " + UUID.randomUUID().toString().substring(0, 6));
    }

    private List<UUID> uuids(String sql, UUID id) {
        return TenantContext.runAs(t.tenantId(), () -> jdbc.sql(sql).param("id", id).query(UUID.class).list());
    }

    private UUID course(String code) {
        return fx.courseIds(t, s.programId()).get(code);
    }

    private UUID addGroup(String catalogYear, String label) {
        JsonNode pathway = fx.pathwayGroup(t, s.programId(), catalogYear, label, "ALL_OF", null, null, List.of(course("COUN 605")));
        for (JsonNode g : pathway.get("groups")) {
            if (g.get("label").asString().equals(label)) {
                return UUID.fromString(g.get("id").asString());
            }
        }
        throw new AssertionError("The group " + label + " is not in the pathway of " + catalogYear);
    }

    private UUID retireFirstGroup() {
        UUID group = fx.pathwayGroupIds(t, s.programId()).get(0);
        assertThat(fx.retirePathwayGroup(t, group, "Superseded by a corrected group")).hasStatus(200);
        return group;
    }

    private JsonNode sign() {
        var signed = rf.sign(t.signer(), s.programId(), "CA", "MEETS");
        assertThat(signed).hasStatus(201);
        return fx.read(signed);
    }

    @Test
    void theAssessmentRecordsTheGroupsItWasEvaluatedAgainst() {
        List<UUID> groups = fx.pathwayGroupIds(t, s.programId());
        assertThat(groups).hasSize(2);
        assertThat(uuids("SELECT pathway_group_id FROM assessment_pathway_group WHERE assessment_id = :id", s.assessmentId()))
                .containsExactlyInAnyOrderElementsOf(groups);
    }

    @Test
    void signingIsRefusedAfterAGroupIsAdded() {
        rf.decideAll(t, s);
        addGroup("2026-27", "Practicum");
        var refused = rf.sign(t.signer(), s.programId(), "CA", "MEETS");
        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).isEqualTo(CHANGED);
    }

    @Test
    void signingIsRefusedAfterAGroupIsRetired() {
        rf.decideAll(t, s);
        retireFirstGroup();
        var refused = rf.sign(t.signer(), s.programId(), "CA", "MEETS");
        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).isEqualTo(CHANGED);
    }

    @Test
    void aGroupOfAnotherCatalogYearDoesNotStopSigningOrReopenAnythingAndCreatesNoEvent() {
        rf.decideAll(t, s);
        JsonNode determination = sign();
        addGroup("2027-28", "Next year's required courses");
        var list = fx.read(mvc.get().uri("/api/v1/programs/" + s.programId() + "/determinations").with(user(t.reviewer())).exchange());
        assertThat(list.get(0).get("status").asString()).isEqualTo("SIGNED");
        assertThat(list.get(0).get("id").asString()).isEqualTo(determination.get("id").asString());
        assertThat(fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange())).isEmpty();
    }

    @Test
    void theSnapshotAndTheHashIncludeTheGroups() {
        rf.decideAll(t, s);
        JsonNode determination = sign();
        UUID id = UUID.fromString(determination.get("id").asString());
        List<UUID> groups = fx.pathwayGroupIds(t, s.programId());

        List<UUID> snapshot = uuids("SELECT pathway_group_id FROM determination_pathway_group WHERE determination_id = :id", id);
        assertThat(snapshot).containsExactlyInAnyOrderElementsOf(groups).hasSize(2);
        List<String> named = new java.util.ArrayList<>();
        determination.get("pathwayGroupIds").forEach(n -> named.add(n.asString()));
        assertThat(named).containsExactlyInAnyOrderElementsOf(groups.stream().map(UUID::toString).toList());
        assertThat(determination.get("versionsHash").asString())
                .isEqualTo(VersionsHash.compute(s.ruleVersionId(), List.of(s.course605Version(), s.course650Version()), groups))
                .isNotEqualTo(VersionsHash.compute(s.ruleVersionId(), List.of(s.course605Version(), s.course650Version()), List.of()));
        var entries = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(id));
        assertThat(entries.get(0).detail().get("pathwayGroupCount")).isEqualTo(2);
    }

    @Test
    void aProgramWithoutGroupsHashesExactlyAsItDidBefore() throws Exception {
        UUID programId = fx.program(t, List.of("UT"));
        UUID courseVersion = fx.course(t, programId, "COUN 605", true);
        UUID syllabus = fx.document(t, programId, "coun605.txt", "SYLLABUS", courseVersion, SYLLABUS_605);
        UUID ruleVersion = fx.approvedRuleVersion(t, "UT", "Demo rule set Utah no groups", "Fictional.", fx.requirements("UT", List.of(
                AssessmentFixtures.subject("Ethics", "coursework in professional ethics and legal standards"))));
        fake.script("MATCH:UT-1", fx.matchOutput("EVIDENCE_FOUND", syllabus, 1,
                "Week 3: Legal standards, confidentiality and duty to warn in counseling practice.", "Week 3 covers it."));
        fx.clearPathway(t, programId);
        UUID assessmentId = fx.runAssessment(t, programId);
        assertThat(uuids("SELECT pathway_group_id FROM assessment_pathway_group WHERE assessment_id = :id", assessmentId)).isEmpty();
        rf.review(t.reviewer(), UUID.fromString(fx.mappingFor(fx.mappings(t, assessmentId, "UT"), "UT-1").get("id").asString()), "ACCEPTED", null);

        var signed = fx.read(rf.sign(t.signer(), programId, "UT", "MEETS"));
        String earlierMaterial = "rule_version:" + ruleVersion + "\ncourse_version:" + courseVersion;
        assertThat(signed.get("versionsHash").asString())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(earlierMaterial.getBytes(StandardCharsets.UTF_8))));
        assertThat(signed.get("pathwayGroupIds")).isEmpty();
    }

    @Test
    void retiringAGroupReopensTheSignedDeterminationAndCreatesTheChangeEvent() {
        rf.decideAll(t, s);
        UUID determinationId = UUID.fromString(sign().get("id").asString());
        UUID group = retireFirstGroup();

        var list = fx.read(mvc.get().uri("/api/v1/programs/" + s.programId() + "/determinations").with(user(t.reviewer())).exchange());
        assertThat(list.get(0).get("status").asString()).isEqualTo("REOPENED");

        JsonNode event = latestChange();
        assertThat(event.get("kind").asString()).isEqualTo("PATHWAY");
        assertThat(event.get("status").asString()).isEqualTo("OPEN");
        assertThat(event.get("pathwayChange").asString()).isEqualTo("RETIRED");
        assertThat(event.get("programId").asString()).isEqualTo(s.programId().toString());
        assertThat(event.get("programName").asString()).isEqualTo("M.S. Clinical Mental Health Counseling");
        assertThat(event.get("oldId").asString()).isEqualTo(group.toString());
        assertThat(event.get("newId").asString()).isEqualTo(group.toString());
        assertThat(event.get("groupLabel").asString()).isIn("Required courses", "Electives");
        assertThat(event.get("reopenedDeterminationIds")).extracting(JsonNode::asString).containsExactly(determinationId.toString());

        UUID eventId = UUID.fromString(event.get("id").asString());
        var created = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(eventId));
        assertThat(created).hasSize(1);
        assertThat(created.get(0).action()).isEqualTo("CHANGE_EVENT_CREATED");
        assertThat(created.get(0).detail()).containsEntry("kind", "PATHWAY").containsEntry("change", "RETIRED")
                .containsEntry("reopenedDeterminations", 1);
        var reopened = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(determinationId));
        assertThat(reopened).extracting(e -> e.action()).containsExactlyInAnyOrder("DETERMINATION_SIGNED", "DETERMINATION_REOPENED");
        assertThat(reopened).filteredOn(e -> e.action().equals("DETERMINATION_REOPENED")).singleElement()
                .satisfies(e -> assertThat(e.detail()).containsEntry("changeEventId", eventId.toString()));
    }

    @Test
    void assessingAgainHandlesThePathwayChangeAndTheNewAssessmentRecordsTheNewPathway() {
        rf.decideAll(t, s);
        retireFirstGroup();
        UUID eventId = UUID.fromString(latestChange().get("id").asString());

        var rerun = mvc.post().uri("/api/v1/change-events/" + eventId + "/rerun").with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(rerun).hasStatus(202);
        runner.runPending();

        assertThat(latestChange().get("status").asString()).isEqualTo("HANDLED");
        var assessments = fx.read(mvc.get().uri("/api/v1/programs/" + s.programId() + "/assessments").with(user(t.reviewer())).exchange());
        UUID newest = UUID.fromString(assessments.get(0).get("id").asString());
        assertThat(newest).isNotEqualTo(s.assessmentId());
        assertThat(uuids("SELECT pathway_group_id FROM assessment_pathway_group WHERE assessment_id = :id", newest))
                .containsExactlyInAnyOrderElementsOf(fx.pathwayGroupIds(t, s.programId())).hasSize(1);
        var undecided = rf.sign(t.signer(), s.programId(), "CA", "MEETS");
        assertThat(undecided).hasStatus(409);
        assertThat(fx.read(undecided).get("detail").asString()).as("the pathway no longer stops it").contains("still need a review decision");
    }

    /** D-669: members are fixed when a group is made, so a course joining one is a replacement group, as one event. */
    @Test
    void aCourseJoiningAGroupReplacesItAndReopensWhatWasSignedWithOneEvent() {
        rf.decideAll(t, s);
        UUID determinationId = UUID.fromString(sign().get("id").asString());
        UUID required = pathwayGroupLabelled("Required courses");
        UUID courseId = course("COUN 605");

        fx.course(t, s.programId(), "COUN 660", true);

        UUID replacement = pathwayGroupLabelled("Required courses");
        assertThat(replacement).isNotEqualTo(required);
        assertThat(fx.pathway(t, s.programId()).get("groups")).hasSize(2);
        assertThat(uuids("SELECT replaces_group_id FROM pathway_group WHERE id = :id", replacement)).containsExactly(required);
        assertThat(uuids("SELECT course_id FROM pathway_group_course WHERE group_id = :id", replacement))
                .containsExactlyInAnyOrder(courseId, course("COUN 660"));
        assertThat(uuids("SELECT course_id FROM pathway_group_course WHERE group_id = :id", required)).as("the old group keeps its members")
                .containsExactly(courseId);
        assertThat(uuids("SELECT group_id FROM pathway_group_retirement WHERE group_id = :id", required)).containsExactly(required);

        var events = fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange());
        assertThat(events).as("one event, not one for the retirement and one for the new group").hasSize(1);
        JsonNode event = events.get(0);
        assertThat(event.get("kind").asString()).isEqualTo("PATHWAY");
        assertThat(event.get("pathwayChange").asString()).isEqualTo("COURSE_ADDED");
        assertThat(event.get("groupLabel").asString()).isEqualTo("Required courses");
        assertThat(event.get("addedCourses").asString()).isEqualTo("COUN 660");
        assertThat(event.get("newId").asString()).isEqualTo(replacement.toString());
        assertThat(event.get("reopenedDeterminationIds")).extracting(JsonNode::asString).containsExactly(determinationId.toString());
        var list = fx.read(mvc.get().uri("/api/v1/programs/" + s.programId() + "/determinations").with(user(t.reviewer())).exchange());
        assertThat(list.get(0).get("status").asString()).isEqualTo("REOPENED");
        assertThat(list.get(0).get("pathwayGroupIds")).as("the determination still names the group it was signed against")
                .extracting(JsonNode::asString).contains(required.toString()).doesNotContain(replacement.toString());

        assertThat(TenantContext.runAs(t.tenantId(), () -> audit.forEntity(required))).extracting(e -> e.action()).contains("PATHWAY_GROUP_RETIRED");
        var created = TenantContext.runAs(t.tenantId(), () -> audit.forEntity(replacement));
        assertThat(created).extracting(e -> e.action()).containsExactly("PATHWAY_GROUP_CREATED");
        assertThat(created.get(0).detail()).containsEntry("replacesGroupId", required.toString());
    }

    @Test
    void signingIsRefusedForAnAssessmentThatRecordedTheGroupACourseThenJoined() {
        rf.decideAll(t, s);
        fx.course(t, s.programId(), "COUN 661", false);
        var refused = rf.sign(t.signer(), s.programId(), "CA", "MEETS");
        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).isEqualTo(CHANGED);
    }

    private UUID pathwayGroupLabelled(String label) {
        for (JsonNode g : fx.pathway(t, s.programId()).get("groups")) {
            if (g.get("label").asString().equals(label)) {
                return UUID.fromString(g.get("id").asString());
            }
        }
        throw new AssertionError("No group " + label);
    }

    @Test
    void theReportListsTheGroupsWithTheirKindAndMinimum() throws Exception {
        rf.decideAll(t, s);
        UUID determinationId = UUID.fromString(sign().get("id").asString());
        var requested = mvc.post().uri("/api/v1/determinations/" + determinationId + "/report").with(user(t.signer())).with(csrf()).exchange();
        assertThat(requested).hasStatus(202);
        UUID reportId = UUID.fromString(fx.read(requested).get("reportId").asString());
        runner.runPending();

        byte[] pdf = mvc.get().uri("/api/v1/reports/" + reportId).with(user(t.reviewer())).exchange().getResponse().getContentAsByteArray();
        String text = new TextExtractor(new NoOcrEngine(), 200, TextExtractor.DEFAULT_PDF_MEMORY).extract(FileType.PDF, pdf).stream().map(p -> p.text()).collect(Collectors.joining("\n"));
        assertThat(text).contains("Pathway groups locked: 2").contains("Pathway group: Required courses, all of")
                .contains("Pathway group: Electives, choose count, minimum not recorded");
    }

    private JsonNode latestChange() {
        var events = fx.read(mvc.get().uri("/api/v1/change-events").with(user(t.reviewer())).exchange());
        return events.get(0);
    }
}
