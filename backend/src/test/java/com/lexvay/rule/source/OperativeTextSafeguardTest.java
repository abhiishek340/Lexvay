package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.rule.source.profile.UtahFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * A source shows operative text before it can count as unchanged (LAW-2, D-802): a page that names the section but has no
 * operative marker, or less operative text than the source says it has, is SUSPECT_CONTENT, never UNCHANGED, whatever the
 * identifier check says.
 */
class OperativeTextSafeguardTest extends AbstractRuleSourceTest {

    private static final String SECTION_TEXT = "(1) An applicant shall complete 66 synthetic semester hours of study under R156-60e.";

    private UUID source(String url, String marker, Integer least) {
        UUID id = register("CA", url);
        govern(id, body -> {
            body.put("expectedIdentifiers", List.of("R156-60e"));
            body.put("operativeMarker", marker);
            body.put("minOperativeChars", least);
        });
        return id;
    }

    private JsonNode governanceOf(UUID id) {
        for (JsonNode listed : body(mvc.get().uri("/api/v1/rule-sources").with(user(t.reviewer())).exchange())) {
            if (listed.get("id").asString().equals(id.toString())) {
                return listed.get("governance");
            }
        }
        throw new AssertionError("The source is not listed");
    }

    @Test
    void aShellThatNamesTheSectionButHasNoOperativeMarkerIsSuspectNotUnchanged() {
        String url = newUrl("html");
        UUID id = source(url, "(1)", null);
        fetcher.html(url, page(SECTION_TEXT));
        runner.runOne();
        assertThat(latestCheck(id)).containsEntry("outcome", "CHANGED");
        String baseline = (String) source(id).get("last_content_hash");
        long versions = count("rule_version");

        fetcher.html(url, UtahFixtures.html("code-shell.html").replace("Section 58-60-405.", "Section R156-60e."));
        checkNow(id);

        var check = latestCheck(id);
        assertThat(check).containsEntry("outcome", "SUSPECT_CONTENT").containsEntry("http_status", 200);
        assertThat((String) check.get("detail")).contains("marker \"(1)\"").contains("shell or an error page");
        assertThat(source(id)).as("the baseline did not move").containsEntry("last_content_hash", baseline);
        assertThat(count("rule_version")).isEqualTo(versions);
    }

    @Test
    void aSourceWithoutAMarkerOrAMinimumIsCheckedAsBefore() {
        String url = newUrl("html");
        UUID id = source(url, null, null);
        fetcher.html(url, UtahFixtures.html("code-shell.html").replace("Section 58-60-405.", "Section R156-60e."));

        runner.runOne();

        assertThat(latestCheck(id)).containsEntry("outcome", "CHANGED");
    }

    @Test
    void lessOperativeTextThanTheSourceSaysItHasIsSuspect() {
        String url = newUrl("html");
        UUID id = source(url, "(1)", 200);
        fetcher.html(url, page(SECTION_TEXT));

        runner.runOne();

        assertThat(latestCheck(id)).containsEntry("outcome", "SUSPECT_CONTENT");
        assertThat((String) latestCheck(id).get("detail")).contains("characters; at least 200 are expected");
        assertThat(source(id)).containsEntry("last_content_hash", null);
    }

    @Test
    void aTextWithTheMarkerAndEnoughOperativeTextIsReadAndThenUnchangedWhenItIs() {
        String url = newUrl("html");
        UUID id = source(url, "(1)", 50);
        fetcher.html(url, page(SECTION_TEXT));

        runner.runOne();
        assertThat(latestCheck(id)).containsEntry("outcome", "CHANGED");
        checkNow(id);

        assertThat(latestCheck(id)).containsEntry("outcome", "UNCHANGED");
    }

    @Test
    void anEditOfSomethingElseKeepsTheSafeguardsAndAnEmptyMarkerAndZeroRemoveThem() {
        String url = newUrl("html");
        UUID id = source(url, "(1)", 50);
        assertThat(governanceOf(id).get("operativeMarker").asString()).isEqualTo("(1)");
        assertThat(governanceOf(id).get("minOperativeChars").asInt()).isEqualTo(50);

        govern(id, body -> body.put("accessNote", "Reviewed again; the safeguards are not mentioned."));
        assertThat(governanceOf(id).get("operativeMarker").asString()).as("a request that does not mention it leaves it").isEqualTo("(1)");
        assertThat(governanceOf(id).get("minOperativeChars").asInt()).isEqualTo(50);

        govern(id, body -> {
            body.put("operativeMarker", "");
            body.put("minOperativeChars", 0);
        });
        assertThat(governanceOf(id).get("operativeMarker").isNull()).isTrue();
        assertThat(governanceOf(id).get("minOperativeChars").isNull()).isTrue();
        assertThat(auditActions(id)).contains("RULE_SOURCE_GOVERNANCE_CHANGED");
    }

    @Test
    void aMarkerOrMinimumTheDatabaseCannotKeepIsRefused() {
        UUID id = register("CA", newUrl("html"));
        var body = governanceBody();
        body.put("operativeMarker", "x".repeat(201));

        assertThat(putGovernance(id, body)).hasStatus(400);

        body.put("operativeMarker", "(1)");
        body.put("minOperativeChars", -1);
        assertThat(putGovernance(id, body)).hasStatus(400);
    }
}
