package com.lexvay.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.document.DocumentKind;
import com.lexvay.document.QuoteVerifier;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Reading a catalog page into proposals and deciding them (AC-3): what is stored and audited, what accepting applies through
 * the existing services, what is refused and leaves everything as it was, and that nothing happens without a person.
 */
class ProposalApiTest extends AbstractCatalogTest {

    UUID programId;
    UUID documentId;
    JsonNode proposals;

    @BeforeEach
    void setUp() {
        programId = fx.program(t, List.of("CA"));
        documentId = storeCatalog(programId, "program-page.html", DocumentKind.DEGREE_PLAN);
        proposals = propose(programId, documentId);
    }

    private JsonNode courses() {
        return fx.read(mvc.get().uri("/api/v1/programs/" + programId + "/courses").with(user(t.reviewer())).exchange());
    }

    private JsonNode course(String code) {
        for (JsonNode course : courses()) {
            if (course.get("code").asString().equals(code)) {
                return course;
            }
        }
        throw new AssertionError("No course " + code);
    }

    private JsonNode facts() {
        return fx.read(mvc.get().uri("/api/v1/programs/" + programId + "/facts").with(user(t.reviewer())).exchange());
    }

    private JsonNode proposal(String id) {
        for (JsonNode proposal : proposals(programId)) {
            if (proposal.get("id").asString().equals(id)) {
                return proposal;
            }
        }
        throw new AssertionError("No proposal " + id);
    }

    private static JsonNode group(JsonNode pathway, String label) {
        for (JsonNode group : pathway.get("groups")) {
            if (group.get("label").asString().equals(label)) {
                return group;
            }
        }
        throw new AssertionError("No group " + label + " in " + pathway);
    }

    @Test
    void readingAPageStoresVerifiedProposalsAppliesNothingAndIsAudited() {
        assertThat(proposals).hasSize(8);
        assertThat(proposals).extracting(p -> p.get("kind").asString()).containsExactlyInAnyOrder("REQUIRED_COURSE", "REQUIRED_COURSE",
                "REQUIRED_COURSE", "REQUIRED_COURSE", "CHOICE_GROUP", "PROGRAM_TOTAL_CREDITS", "PRACTICUM_HOURS", "INTERNSHIP_HOURS");
        for (JsonNode proposal : proposals) {
            var page = fx.read(mvc.get().uri("/api/v1/documents/" + documentId + "/pages/" + proposal.get("pageNumber").asInt())
                    .with(user(t.reviewer())).exchange());
            String text = page.get("text").asString();
            int start = proposal.get("charStart").asInt();
            int end = proposal.get("charEnd").asInt();
            assertThat(text.substring(start, end)).isEqualTo(proposal.get("quote").asString());
            assertThat(QuoteVerifier.find(text, proposal.get("quote").asString())).hasValueSatisfying(m -> assertThat(m.charStart()).isEqualTo(start));
            assertThat(proposal.get("parserVersion").asString()).isEqualTo("modern-catalog-1");
            assertThat(proposal.get("decision").isNull()).isTrue();
            assertThat(proposal.get("applied")).isEmpty();
        }
        assertThat(courses()).isEmpty();
        assertThat(facts()).isEmpty();
        assertThat(fx.pathway(t, programId).get("groups")).isEmpty();
        var entries = auditOf(documentId).stream().filter(e -> e.action().equals("ACADEMIC_FACTS_PROPOSED")).toList();
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).detail()).containsEntry("proposed", 8).containsEntry("dropped", 0).containsEntry("parserVersion", "modern-catalog-1")
                .containsEntry("programId", programId.toString());
        assertThat(entries.get(0).userId()).isEqualTo(t.reviewer().id());
    }

    @Test
    void theReadingsJobCarriesItsCountsAsItsResultAndTheAuditEntryStaysTheRecord() {
        UUID program = fx.program(t, List.of("CA"));
        UUID document = storeCatalog(program, "program-page.html", DocumentKind.DEGREE_PLAN);
        var asked = requestProposals(t.reviewer(), program, document);
        assertThat(asked).hasStatus(202);
        String jobId = fx.read(asked).get("jobId").asString();
        runner.runPending();

        var job = fx.read(mvc.get().uri("/api/v1/jobs/" + jobId).with(user(t.contributor())).exchange());

        assertThat(job.get("status").asString()).isEqualTo("DONE");
        assertThat(job.get("result").get("type").asString()).isEqualTo("PROPOSE_ACADEMIC_FACTS");
        assertThat(job.get("result").get("proposed").asInt()).isEqualTo(8);
        assertThat(job.get("result").get("dropped").asInt()).isZero();
        assertThat(auditOf(document)).filteredOn(e -> e.action().equals("ACADEMIC_FACTS_PROPOSED")).singleElement()
                .satisfies(e -> assertThat(e.detail()).containsEntry("jobId", jobId).containsEntry("proposed", 8).containsEntry("dropped", 0));
    }

    @Test
    void readingTheSamePageAgainAddsNothing() {
        assertThat(propose(programId, documentId)).hasSize(8);

        var entries = auditOf(documentId).stream().filter(e -> e.action().equals("ACADEMIC_FACTS_PROPOSED")).toList();
        assertThat(entries).extracting(e -> e.detail().get("proposed")).containsExactlyInAnyOrder(8, 0);
    }

    @Test
    void onlyAdministratorsAndReviewersAskForAReadingAndDecide() {
        assertThat(requestProposals(t.contributor(), programId, documentId)).hasStatus(403);
        assertThat(requestProposals(t.signer(), programId, documentId)).hasStatus(403);
        assertThat(requestProposals(t.admin(), programId, documentId)).hasStatus(202);
        runner.runPending();
        JsonNode any = proposals(programId).get(0);
        assertThat(decide(t.contributor(), any, "REJECTED", "No")).hasStatus(403);
        assertThat(decide(t.signer(), any, "REJECTED", "No")).hasStatus(403);
        assertThat(decide(t.admin(), any, "REJECTED", "Not needed")).hasStatus(200);
    }

    @Test
    void aDocumentThatIsNotACatalogOrNotOfTheProgramOrNotReadYetIsRefused() {
        UUID syllabus = fx.document(t, programId, "syllabus.txt", "SYLLABUS", null, SYLLABUS_605);
        assertThat(requestProposals(t.reviewer(), programId, syllabus)).hasStatus(400);

        UUID otherProgram = fx.program(t, List.of("CA"));
        assertThat(requestProposals(t.reviewer(), otherProgram, documentId)).hasStatus(404);
        assertThat(requestProposals(t.reviewer(), programId, UUID.randomUUID())).hasStatus(404);

        UUID unread = com.lexvay.common.TenantContext.runAs(t.tenantId(), () -> transaction.execute(status -> documentService.store(programId,
                "no-credits-column.html", CatalogFixtures.bytes("no-credits-column.html"), DocumentKind.HANDBOOK, null,
                com.lexvay.document.FileType.HTML))).documentId();
        assertThat(requestProposals(t.reviewer(), programId, unread)).hasStatus(409);
        runner.runPending();
    }

    @Test
    void acceptingARequiredCourseCreatesItInTheRequiredGroupAndLinksBackToTheProposal() {
        JsonNode ethics = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 602");

        JsonNode decided = accept(ethics);

        assertThat(decided.get("decision").get("outcome").asString()).isEqualTo("ACCEPTED");
        assertThat(decided.get("decision").get("decidedByName").asString()).isEqualTo(t.reviewer().displayName());
        JsonNode course = course("COUN 602");
        assertThat(course.get("title").asString()).isEqualTo("Ethics and Professional Identity");
        assertThat(course.get("versions").get(0).get("credits").decimalValue()).isEqualByComparingTo("3");
        assertThat(course.get("versions").get(0).get("required").asBoolean()).isTrue();
        assertThat(course.get("versions").get(0).get("creditUnit").asString()).isEqualTo("SEMESTER");
        assertThat(group(fx.pathway(t, programId), "Required courses").get("members")).hasSize(1);
        assertThat(decided.get("applied")).hasSize(1);
        assertThat(decided.get("applied").get(0).get("kind").asString()).isEqualTo("COURSE");
        assertThat(decided.get("applied").get(0).get("effect").asString()).isEqualTo("CREATED");
        assertThat(decided.get("applied").get(0).get("id").asString()).isEqualTo(course.get("id").asString());
        assertThat(count("SELECT count(*) FROM academic_proposal_entity WHERE proposal_id = ?::uuid AND entity_id = ?::uuid AND outcome = 'CREATED'",
                ethics.get("id").asString(), course.get("id").asString())).isEqualTo(1);
        var entries = auditOf(UUID.fromString(ethics.get("id").asString()));
        assertThat(entries).extracting(e -> e.action()).containsExactly("ACADEMIC_PROPOSAL_DECIDED");
        assertThat(entries.get(0).userId()).isEqualTo(t.reviewer().id());
        assertThat(entries.get(0).detail()).containsEntry("decision", "ACCEPTED").containsEntry("kind", "REQUIRED_COURSE");
        assertThat(courses()).hasSize(1);
        assertThat(proposals(programId)).filteredOn(p -> !p.get("decision").isNull()).hasSize(1);
    }

    @Test
    void aCreditsRangeIsNeverNarrowedSoTheCourseIsMadeWithItsCreditsNotRecorded() {
        JsonNode lab = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 610");
        assertThat(lab.get("payload").get("credits").get("min").decimalValue()).isEqualByComparingTo("3");
        assertThat(lab.get("payload").get("credits").get("max").decimalValue()).isEqualByComparingTo("4");

        accept(lab);

        assertThat(course("COUN 610").get("versions").get(0).get("credits").isNull()).isTrue();
    }

    @Test
    void theCreditUnitIsTheOneThePersonStates() {
        JsonNode foundations = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601");

        assertThat(decide(t.reviewer(), foundations.get("id").asString(), Map.of("decision", "ACCEPTED", "creditUnit", "QUARTER"))).hasStatus(200);

        assertThat(course("COUN 601").get("versions").get(0).get("creditUnit").asString()).isEqualTo("QUARTER");
    }

    @Test
    void acceptingAChoiceGroupCreatesItsMembersAndTheCitedGroup() {
        JsonNode block = proposalOf(proposals, "CHOICE_GROUP", null, null);

        JsonNode decided = accept(block);

        assertThat(decided.get("applied")).hasSize(4);
        assertThat(decided.get("applied")).filteredOn(a -> a.get("kind").asString().equals("COURSE") && a.get("effect").asString().equals("CREATED")).hasSize(3);
        assertThat(decided.get("applied")).filteredOn(a -> a.get("kind").asString().equals("PATHWAY_GROUP")).hasSize(1);
        JsonNode pathway = fx.pathway(t, programId);
        assertThat(pathway.get("groups")).hasSize(1);
        JsonNode group = group(pathway, "Choose 2 of the following");
        assertThat(group.get("kind").asString()).isEqualTo("CHOOSE_COUNT");
        assertThat(group.get("minCount").asInt()).isEqualTo(2);
        assertThat(group.get("members")).extracting(m -> m.get("code").asString()).containsExactly("COUN 645", "COUN 650", "COUN 655");
        assertThat(group.get("members").get(0).get("credits").decimalValue()).isEqualByComparingTo("3");
        assertThat(QuoteVerifier.normalizeWhitespace(group.get("citation").get("quote").asString()))
                .isEqualTo(QuoteVerifier.normalizeWhitespace(block.get("quote").asString()));
        assertThat(course("COUN 650").get("versions").get(0).get("required").asBoolean()).isFalse();
        assertThat(count("SELECT count(*) FROM academic_proposal_entity WHERE proposal_id = ?::uuid", block.get("id").asString())).isEqualTo(4);
    }

    @Test
    void creditsThatDifferFromTheProgramRefuseTheDecisionAndChangeNothing() {
        fx.course(t, programId, "COUN 601", true, "4");
        JsonNode foundations = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601");

        var refused = decide(t.reviewer(), foundations, "ACCEPTED", null);

        assertThat(refused).hasStatus(409);
        String detail = fx.read(refused).get("detail").asString();
        assertThat(detail).isEqualTo("COUN 601 is already in the program with 4 credits; this page says 3. Nothing was changed. "
                + "A person can add a new version of the course.");
        assertThat(proposal(foundations.get("id").asString()).get("decision").isNull()).isTrue();
        assertThat(courses()).hasSize(1);
        assertThat(course("COUN 601").get("versions")).hasSize(1);
        assertThat(course("COUN 601").get("versions").get(0).get("credits").decimalValue()).isEqualByComparingTo("4");
        assertThat(count("SELECT count(*) FROM academic_proposal_entity")).isZero();
    }

    @Test
    void aCourseThatAlreadySaysTheSameIsMatchedAndNotMadeAgain() {
        fx.course(t, programId, "COUN 601", true, "3");
        fx.course(t, programId, "COUN 610", true, "4");

        JsonNode foundations = accept(proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601"));
        JsonNode lab = accept(proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 610"));

        assertThat(foundations.get("applied").get(0).get("effect").asString()).isEqualTo("MATCHED");
        assertThat(lab.get("applied").get(0).get("effect").asString()).as("4 is one of 3 to 4").isEqualTo("MATCHED");
        assertThat(courses()).hasSize(2);
        assertThat(course("COUN 601").get("versions")).hasSize(1);
    }

    @Test
    void aCourseWhoseCreditsAreNotRecordedOrOutsideTheRangeIsAConflict() {
        fx.course(t, programId, "COUN 601", true);
        fx.course(t, programId, "COUN 610", true, "5");

        assertThat(decide(t.reviewer(), proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601"), "ACCEPTED", null)).hasStatus(409);
        var outside = decide(t.reviewer(), proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 610"), "ACCEPTED", null);

        assertThat(outside).hasStatus(409);
        assertThat(fx.read(outside).get("detail").asString()).contains("COUN 610").contains("5 credits").contains("3 to 4");
    }

    @Test
    void aGroupWhoseMemberAlreadyExistsWithOtherCreditsIsRefusedAndMakesNothing() {
        fx.course(t, programId, "COUN 645", false, "6");

        var refused = decide(t.reviewer(), proposalOf(proposals, "CHOICE_GROUP", null, null), "ACCEPTED", null);

        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).contains("COUN 645").contains("6 credits");
        assertThat(courses()).hasSize(1);
        assertThat(fx.pathway(t, programId).get("groups").size()).isEqualTo(1);
    }

    @Test
    void aGroupWithTheSameMembersAsAGroupInForceIsRefusedWithItsName() {
        for (String code : List.of("COUN 645", "COUN 650", "COUN 655")) {
            fx.course(t, programId, code, false, "3");
        }
        var ids = fx.courseIds(t, programId);
        fx.clearPathway(t, programId);
        fx.pathwayGroup(t, programId, "2026-27", "Electives: choose 2 of 3", "CHOOSE_COUNT", 2, null,
                List.of(ids.get("COUN 645"), ids.get("COUN 650"), ids.get("COUN 655")));

        var refused = decide(t.reviewer(), proposalOf(proposals, "CHOICE_GROUP", null, null), "ACCEPTED", null);

        assertThat(refused).hasStatus(409);
        assertThat(fx.read(refused).get("detail").asString()).contains("Electives: choose 2 of 3");
        assertThat(fx.pathway(t, programId).get("groups")).hasSize(1);
    }

    @Test
    void rejectingNeedsAReasonAppliesNothingAndIsFinal() {
        JsonNode foundations = proposalOf(proposals, "REQUIRED_COURSE", "code", "COUN 601");

        assertThat(decide(t.reviewer(), foundations, "REJECTED", null)).hasStatus(400);
        assertThat(decide(t.reviewer(), foundations, "REJECTED", "   ")).hasStatus(400);
        JsonNode rejected = fx.read(decide(t.reviewer(), foundations, "REJECTED", "This course moved to the 2027 catalog"));

        assertThat(rejected.get("decision").get("outcome").asString()).isEqualTo("REJECTED");
        assertThat(rejected.get("decision").get("reason").asString()).isEqualTo("This course moved to the 2027 catalog");
        assertThat(rejected.get("applied")).isEmpty();
        assertThat(courses()).isEmpty();
        assertThat(decide(t.reviewer(), foundations, "ACCEPTED", null)).hasStatus(409);
        assertThat(decide(t.reviewer(), foundations, "REJECTED", "Again")).hasStatus(409);
        assertThat(courses()).isEmpty();
        var entries = auditOf(UUID.fromString(foundations.get("id").asString()));
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).detail()).containsEntry("decision", "REJECTED").containsEntry("reason", "This course moved to the 2027 catalog");
    }

    @Test
    void anUnknownProposalIsNotFound() {
        assertThat(decide(t.reviewer(), UUID.randomUUID().toString(), Map.of("decision", "ACCEPTED"))).hasStatus(404);
    }

    @Test
    void acceptingTheProgramStatementsRecordsThemAsFactsThroughTheFactService() {
        for (String kind : List.of("PROGRAM_TOTAL_CREDITS", "PRACTICUM_HOURS", "INTERNSHIP_HOURS")) {
            JsonNode decided = accept(proposalOf(proposals, kind, null, null));
            assertThat(decided.get("applied").get(0).get("kind").asString()).isEqualTo("PROGRAM_FACT");
            assertThat(decided.get("applied").get(0).get("effect").asString()).isEqualTo("CREATED");
        }

        JsonNode facts = facts();
        assertThat(facts).hasSize(3);
        assertThat(facts).extracting(f -> f.get("key").asString()).containsExactlyInAnyOrder("TOTAL_CREDITS", "PRACTICUM_HOURS", "INTERNSHIP_HOURS");
        assertThat(facts).filteredOn(f -> f.get("key").asString().equals("INTERNSHIP_HOURS")).first()
                .satisfies(f -> assertThat(f.get("value").decimalValue()).isEqualByComparingTo("600"));
    }

    @Test
    void aFactTheProgramAlreadyRecordsIsMatchedWhenEqualAndAConflictWhenNot() {
        assertThat(fx.fact(t, programId, "TOTAL_CREDITS", "60", documentId, 1, "The degree requires a total of 60 semester credit hours.")).hasStatus(201);
        assertThat(fx.fact(t, programId, "PRACTICUM_HOURS", "120", documentId, 1, "Practicum: 100 hours")).hasStatus(201);

        JsonNode total = accept(proposalOf(proposals, "PROGRAM_TOTAL_CREDITS", null, null));
        var practicum = decide(t.reviewer(), proposalOf(proposals, "PRACTICUM_HOURS", null, null), "ACCEPTED", null);

        assertThat(total.get("applied").get(0).get("effect").asString()).isEqualTo("MATCHED");
        assertThat(practicum).hasStatus(409);
        assertThat(fx.read(practicum).get("detail").asString()).contains("practicum hours").contains("120").contains("100");
        assertThat(facts()).hasSize(2);
    }

    @Test
    void anAcceptedDescriptionIsRecordedAsEvidenceAndAppliesNothing() {
        UUID courseDocument = storeCatalog(programId, "course-pages.html", DocumentKind.HANDBOOK);
        JsonNode all = propose(programId, courseDocument);
        JsonNode description = proposalOf(all, "COURSE_DESCRIPTION", "code", "COUN 601");

        JsonNode decided = accept(description);

        assertThat(decided.get("decision").get("outcome").asString()).isEqualTo("ACCEPTED");
        assertThat(decided.get("applied")).isEmpty();
        assertThat(courses()).isEmpty();
        assertThat(description.get("payload").get("text").asString()).startsWith("Introduces the history");
    }

    @Test
    void theProposalsOfAnotherProgramAreNotListed() {
        UUID other = fx.program(t, List.of("CA"));

        assertThat(proposals(other)).isEmpty();
        assertThat(mvc.get().uri("/api/v1/programs/" + UUID.randomUUID() + "/proposals").with(user(t.reviewer())).exchange()).hasStatus(404);
    }
}
