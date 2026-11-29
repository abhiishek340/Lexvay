package com.lexvay.rule.source;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.document.FileType;
import com.lexvay.document.QuoteVerifier;
import com.lexvay.document.TextExtractor;
import com.lexvay.rule.source.SourceReplay.Step;
import com.lexvay.rule.source.profile.UtahFixtures;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/**
 * Utah sources through the real job (RG-3): scripted sequences of synthetic pages are replayed one check at a time
 * through the API and the job queue, and what the monitor records is read back. No Utah host is fetched; the addresses
 * are only the names the profiles key on, and the test fetcher opens no connection.
 */
class UtahSourceReplayTest extends AbstractRuleSourceTest {

    private static final String FILING = "https://rules.utah.gov/publicat/bulletin/2099/20990101/99999.htm";
    private static final String SECTION = "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.html";
    private static final String RULE = "https://adminrules.utah.gov/public/rule/R156-60e/Current%20Rules";

    @Autowired RuleSourceService service;
    @Autowired TextExtractor extractor;

    /** A Utah source whose access nobody reviewed, as an imported one is, expecting the given identifiers in its text. */
    private UUID utahSource(String url, String... expectedIdentifiers) {
        UUID id = inTenant(() -> service.register(new CreateRuleSourceRequest("UT", LICENSE, "Synthetic source", url, 24)));
        Map<String, Object> body = governanceBody();
        body.put("allowedHosts", List.of(URI.create(url).getHost()));
        body.put("expectedIdentifiers", List.of(expectedIdentifiers));
        body.put("accessStatus", "UNREVIEWED");
        assertThat(putGovernance(id, body)).hasStatus(200);
        return id;
    }

    /** One step of the replay: the address answers it, the check job runs, and the check it recorded is returned. */
    private Map<String, Object> step(SourceReplay replay, UUID sourceId) {
        replay.serveNext();
        checkNow(sourceId);
        return latestCheck(sourceId);
    }

    private JsonNode view(UUID ruleVersionId) {
        return body(mvc.get().uri("/api/v1/rule-versions/" + ruleVersionId).with(user(t.reviewer())).exchange());
    }

    private String storedText(Object documentId) {
        return inTenant(() -> jdbc.sql("SELECT string_agg(text, E'\\n' ORDER BY page_number) FROM document_page WHERE document_id = :id")
                .param("id", documentId).query(String.class).single());
    }

    private Map<String, Object> checkRow(Object checkId) {
        return inTenant(() -> jdbc.sql("SELECT id, outcome, document_id, detail FROM rule_source_check WHERE id = :id")
                .param("id", checkId).query().singleRow());
    }

    /** The replay of a filing that is proposed (A), changed while proposed (B: one hour figure) and then noticed as effective (C). */
    private SourceReplay filingReplay() {
        return new SourceReplay(fetcher, FILING, List.of(Step.version("bulletin-proposed.html"),
                Step.version("bulletin-change-in-proposed.html"), Step.version("bulletin-notice-of-effective-date.html")));
    }

    @Test
    void aThenBThenCKeepsOneDraftAndTwoQueuedObservationsInOrderAndNothingBecomesEffective() {
        UUID sourceId = utahSource(FILING, "R156-60e");
        SourceReplay replay = filingReplay();
        long versions = count("rule_version");
        long statusRows = count("rule_version_status");

        Map<String, Object> a = step(replay, sourceId);
        String baseline = (String) source(sourceId).get("last_content_hash");
        Map<String, Object> b = step(replay, sourceId);
        Map<String, Object> c = step(replay, sourceId);

        assertThat(replay.finished()).isTrue();
        assertThat(List.of(a.get("outcome"), b.get("outcome"), c.get("outcome"))).containsExactly("CHANGED", "CHANGED_QUEUED", "CHANGED_QUEUED");
        UUID draftId = (UUID) a.get("rule_version_id");
        assertThat(b.get("rule_version_id")).isEqualTo(draftId);
        assertThat(c.get("rule_version_id")).isEqualTo(draftId);
        assertThat(count("rule_version")).as("one draft, not three").isEqualTo(versions + 1);
        assertThat(source(sourceId).get("last_content_hash")).as("the baseline stays the drafted text").isEqualTo(baseline);

        JsonNode draft = view(draftId);
        assertThat(draft.get("queuedObservations")).hasSize(2);
        assertThat(draft.get("queuedObservations").get(0).get("documentId").asString()).isEqualTo(b.get("document_id").toString());
        assertThat(draft.get("queuedObservations").get(1).get("documentId").asString()).isEqualTo(c.get("document_id").toString());
        assertThat(draft.get("legalStatus").asString()).isEqualTo("UNKNOWN");
        assertThat(draft.get("effectiveFrom").isNull()).as("nothing became effective").isTrue();
        assertThat(draft.get("datesBasis").isNull()).isTrue();
        assertThat(ruleVersion(draftId)).containsEntry("legal_status", "UNKNOWN").containsEntry("effective_from", null);
        assertThat(count("rule_version_status")).as("no one recorded anything").isEqualTo(statusRows);

        JsonNode proposed = draft.get("datesProposed");
        assertThat(proposed).hasSize(3);
        assertThat(List.of(proposed.get(0).get("queued").asBoolean(), proposed.get(1).get("queued").asBoolean(),
                proposed.get(2).get("queued").asBoolean())).containsExactly(false, true, true);
        assertThat(List.of(proposed.get(0).get("suggestedStatus").asString(), proposed.get(1).get("suggestedStatus").asString(),
                proposed.get(2).get("suggestedStatus").asString())).containsExactly("PROPOSED", "PROPOSED", "FINAL_NOT_EFFECTIVE");
        for (int i = 0; i < 2; i++) {
            assertThat(proposed.get(i).get("dates")).as("the proposal and its change state no effective date, only the day it may take effect")
                    .extracting(date -> date.get("kind").asString()).doesNotContain("EFFECTIVE").contains("ANTICIPATED_EFFECTIVE");
        }
        assertThat(proposed.get(2).get("versionKey").asString()).isEqualTo("99999");
        assertThat(proposed.get(2).get("dates")).hasSize(1);
        assertThat(proposed.get(2).get("dates").get(0).get("kind").asString()).isEqualTo("EFFECTIVE");
        assertThat(proposed.get(2).get("dates").get(0).get("date").asString()).isEqualTo("2099-07-01");
        assertThat(proposed.get(2).get("dates").get(0).get("datesBasis").asString())
                .isEqualTo("\"effective on: 07/01/2099\" (" + FILING + ")");

        for (JsonNode observation : proposed) {
            String stored = storedText(checkRow(UUID.fromString(observation.get("checkId").asString())).get("document_id"));
            assertThat(observation.get("dates")).isNotEmpty();
            for (JsonNode date : observation.get("dates")) {
                String quote = date.get("quote").asString();
                assertThat(QuoteVerifier.find(stored, quote)).as(quote).hasValueSatisfying(match -> {
                    assertThat(match.charStart()).isEqualTo(date.get("startOffset").asInt());
                    assertThat(match.charEnd()).isEqualTo(date.get("endOffset").asInt());
                });
            }
        }
        assertThat((String) a.get("detail")).contains("Source version label: 99999.").contains("Identifiers: DAR File No. 99999, R156-60e.");
    }

    @Test
    void aReviewerAcceptsTheProposedDatesThroughTheStatusEndpointAndOnlyThenTheyAreTheVersionsOwn() {
        UUID sourceId = utahSource(FILING, "R156-60e");
        SourceReplay replay = filingReplay();
        UUID draftId = (UUID) step(replay, sourceId).get("rule_version_id");
        step(replay, sourceId);
        step(replay, sourceId);
        JsonNode notice = view(draftId).get("datesProposed").get(2);

        var accepted = mvc.post().uri("/api/v1/rule-versions/" + draftId + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "legalStatus", notice.get("suggestedStatus").asString(),
                        "effectiveFrom", notice.get("dates").get(0).get("date").asString(),
                        "datesBasis", notice.get("dates").get(0).get("datesBasis").asString()))).exchange();

        assertThat(accepted).hasStatus(200);
        JsonNode after = view(draftId);
        assertThat(after.get("legalStatus").asString()).isEqualTo("FINAL_NOT_EFFECTIVE");
        assertThat(after.get("effectiveFrom").asString()).isEqualTo("2099-07-01");
        assertThat(after.get("datesBasis").asString()).contains("effective on: 07/01/2099").contains(FILING);
        assertThat(auditActions(draftId)).contains("RULE_STATUS_RECORDED");
    }

    @Test
    void theDayAProposedRuleMayBecomeEffectiveIsShownAsAnticipatedAndIsRefusedAsItsEffectiveDate() {
        UUID sourceId = utahSource(FILING, "R156-60e");
        UUID draftId = (UUID) step(filingReplay(), sourceId).get("rule_version_id");
        JsonNode proposed = view(draftId).get("datesProposed").get(0);

        assertThat(proposed.get("dates")).extracting(date -> date.get("kind").asString()).containsExactly("PUBLISHED", "ANTICIPATED_EFFECTIVE");
        JsonNode anticipated = proposed.get("dates").get(1);
        assertThat(anticipated.get("label").asString()).isEqualTo("Agency's anticipated date (not an effective date)");
        assertThat(anticipated.get("datesBasis").isNull()).as("nothing pre-fills a basis from it").isTrue();
        assertThat(anticipated.get("quote").asString()).contains("may become effective on: 07/01/2099");
        assertThat(proposed.get("dates").get(0).get("datesBasis").isNull()).as("a publication date keeps its basis").isFalse();

        var refused = mvc.post().uri("/api/v1/rule-versions/" + draftId + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("legalStatus", "FINAL_NOT_EFFECTIVE",
                        "effectiveFrom", anticipated.get("date").asString(), "datesBasis", anticipated.get("quote").asString()))).exchange();

        assertThat(refused).hasStatus(409);
        assertThat(refused).bodyText().contains("not the effective date");
        assertThat(view(draftId).get("legalStatus").asString()).as("nothing was recorded").isEqualTo("UNKNOWN");
        assertThat(auditActions(draftId)).doesNotContain("RULE_STATUS_RECORDED");

        var proposedOnly = mvc.post().uri("/api/v1/rule-versions/" + draftId + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("legalStatus", "PROPOSED",
                        "publishedAt", "2000-01-01", "datesBasis", proposed.get("dates").get(0).get("datesBasis").asString()))).exchange();

        assertThat(proposedOnly).hasStatus(200);
        JsonNode after = view(draftId);
        assertThat(after.get("legalStatus").asString()).isEqualTo("PROPOSED");
        assertThat(after.get("effectiveFrom").isNull()).isTrue();
        assertThat(after.get("attention").asString()).as("derived from the publication date, 120 days on, never stored")
                .isEqualTo("Check for a notice of effective date or lapse (R15-4-5a)");
        assertThat(view(draftId).get("attention").asString()).isNotEmpty();
    }

    @Test
    void aChangeOfFurnitureOnlyIsUnchangedAndAChangedHourFigureIsStillAChange() {
        UUID sourceId = utahSource(SECTION, "58-60-405");
        String furniture = UtahFixtures.html("code-section-furniture-changed.html");
        String hours = UtahFixtures.html("code-section.html").replace("1000 synthetic hours", "1500 synthetic hours");
        SourceReplay replay = new SourceReplay(fetcher, SECTION, List.of(Step.version("code-section.html"), Step.html(furniture),
                Step.version("code-section.html"), Step.html(hours)));

        Map<String, Object> first = step(replay, sourceId);
        long documents = count("document");
        long versions = count("rule_version");
        long hints = count("source_observation_hint");
        Map<String, Object> navigationAndFooterEdited = step(replay, sourceId);
        Map<String, Object> backAgain = step(replay, sourceId);
        Map<String, Object> hourFigureEdited = step(replay, sourceId);

        assertThat(first).containsEntry("outcome", "CHANGED");
        assertThat(navigationAndFooterEdited).containsEntry("outcome", "UNCHANGED");
        assertThat(navigationAndFooterEdited.get("content_hash")).isEqualTo(first.get("content_hash"));
        assertThat(backAgain).containsEntry("outcome", "UNCHANGED");
        assertThat(hourFigureEdited).containsEntry("outcome", "CHANGED_QUEUED");
        assertThat(count("document")).as("only the real change stored a document").isEqualTo(documents + 1);
        assertThat(count("rule_version")).isEqualTo(versions);
        assertThat(hints).as("the first observation stated one date").isEqualTo(1);
        assertThat(count("source_observation_hint")).as("and the hour figure change stated it again").isEqualTo(2);
    }

    @Test
    void aPageAtTheRulePathWithoutTheRuleNumberIsSuspectAndMovesNothing() {
        UUID sourceId = utahSource(RULE, "R156-60e");
        long documents = count("document");
        long versions = count("rule_version");
        SourceReplay replay = new SourceReplay(fetcher, RULE, List.of(Step.version("wrong-page.html"), Step.version("admin-rule.html")));

        Map<String, Object> wrong = step(replay, sourceId);

        assertThat(wrong).containsEntry("outcome", "SUSPECT_CONTENT");
        assertThat((String) wrong.get("detail")).contains("R156-60e");
        assertThat(source(sourceId).get("last_content_hash")).as("the baseline did not move").isNull();
        assertThat(count("document")).isEqualTo(documents);
        assertThat(count("rule_version")).isEqualTo(versions);
        assertThat(count("source_observation_hint")).isZero();

        Map<String, Object> right = step(replay, sourceId);

        assertThat(right).containsEntry("outcome", "CHANGED");
        assertThat((String) right.get("detail")).contains("Source version label: 2098-12-31.")
                .contains("Identifiers: R156-60e, R156-60e-101.1, R156-60e-302.4, 58-1-106, 58-60-205.");
    }

    @Test
    void theReplayServesEveryKindOfStepAndTheBaselineSurvivesThemAll() {
        UUID sourceId = utahSource(SECTION, "58-60-405");
        SourceReplay replay = new SourceReplay(fetcher, SECTION, List.of(Step.version("code-section.html"), Step.notModified(),
                Step.blockPage(), Step.unavailable(Duration.ofSeconds(90)), Step.version("code-section-furniture-changed.html")));

        Map<String, Object> first = step(replay, sourceId);
        Map<String, Object> notModified = step(replay, sourceId);
        Map<String, Object> blocked = step(replay, sourceId);
        Map<String, Object> unavailable = step(replay, sourceId);
        forgetHostRows();
        Map<String, Object> furnitureOnly = step(replay, sourceId);

        assertThat(first).containsEntry("outcome", "CHANGED");
        assertThat(notModified).containsEntry("outcome", "NOT_MODIFIED").containsEntry("http_status", 304);
        assertThat(blocked).containsEntry("outcome", "SUSPECT_CONTENT");
        assertThat(unavailable).containsEntry("outcome", "FETCH_FAILED").containsEntry("http_status", 503);
        assertThat(furnitureOnly).containsEntry("outcome", "UNCHANGED").containsEntry("content_hash", first.get("content_hash"));
        assertThat(source(sourceId).get("last_content_hash")).isEqualTo(first.get("content_hash"));
    }

    @Test
    void aVersionedFileNameWithADatePairAndNoDateInTheTextGivesNoHintAndKeepsItsLabel() {
        String versioned = "https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2026050620260701.html";
        UUID sourceId = utahSource(versioned, "58-60-405");
        SourceReplay replay = new SourceReplay(fetcher, versioned, List.of(Step.version("code-section-no-dates.html")));

        Map<String, Object> check = step(replay, sourceId);

        assertThat(check).containsEntry("outcome", "CHANGED");
        assertThat((String) check.get("detail")).contains("Source version label: 2026050620260701.");
        assertThat(count("source_observation_hint")).isZero();
        assertThat(view((UUID) check.get("rule_version_id")).get("datesProposed")).isEmpty();
    }

    @Test
    void aSourceBaselinedBeforeProfilesIsRebaselinedOnceWithoutADraft() {
        UUID sourceId = utahSource(SECTION, "58-60-405");
        SourceReplay replay = new SourceReplay(fetcher, SECTION, List.of(Step.version("code-section.html"),
                Step.version("code-section-furniture-changed.html"), Step.version("code-section-furniture-changed.html")));
        step(replay, sourceId);
        // What a source monitored before RG-3 holds: the hash of the whole page text, and no profile of its own.
        String legacyHash = ContentHash.of(ContentHash.text(extractor.extract(FileType.HTML,
                UtahFixtures.html("code-section.html").getBytes(StandardCharsets.UTF_8))));
        inTenant(() -> jdbc.sql("UPDATE rule_source SET last_content_hash = :hash, baseline_profile = 'GENERIC' WHERE id = :id")
                .param("hash", legacyHash).param("id", sourceId).update());
        long versions = count("rule_version");
        long documents = count("document");

        Map<String, Object> rebaselined = step(replay, sourceId);
        String operativeHash = (String) source(sourceId).get("last_content_hash");
        Map<String, Object> next = step(replay, sourceId);

        assertThat(rebaselined).containsEntry("outcome", "UNCHANGED").containsEntry("detail", "re-baselined (RG-3)");
        assertThat(operativeHash).isNotEqualTo(legacyHash).isEqualTo(rebaselined.get("content_hash"));
        assertThat(inTenant(() -> jdbc.sql("SELECT baseline_profile FROM rule_source WHERE id = :id").param("id", sourceId)
                .query(String.class).single())).isEqualTo("utah-code-section-2");
        assertThat(count("rule_version")).as("no draft for the difference").isEqualTo(versions);
        assertThat(count("document")).isEqualTo(documents);
        assertThat(next).as("it happens once").containsEntry("outcome", "UNCHANGED").containsEntry("detail", null);
    }

    @Test
    void aSourceNoProfileKnowsIsHashedAsBeforeAndNeverRebaselined() {
        String url = newUrl("html");
        fetcher.html(url, page("Applicants need 66 semester hours."));
        UUID sourceId = register("CA", url);
        runner.runOne();
        String baseline = (String) source(sourceId).get("last_content_hash");

        checkNow(sourceId);

        assertThat(baseline).isEqualTo(ContentHash.of(ContentHash.text(extractor.extract(FileType.HTML,
                page("Applicants need 66 semester hours.").getBytes(StandardCharsets.UTF_8)))));
        assertThat(latestCheck(sourceId)).containsEntry("outcome", "UNCHANGED").containsEntry("detail", null);
        assertThat(inTenant(() -> jdbc.sql("SELECT baseline_profile FROM rule_source WHERE id = :id").param("id", sourceId)
                .query(String.class).single())).isEqualTo("GENERIC");
        assertThat(count("source_observation_hint")).isZero();
    }
}
