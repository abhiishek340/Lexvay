package com.lexvay.rule.source;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.lexvay.job.Job;
import com.lexvay.job.JobStatus;
import com.lexvay.job.JobType;
import com.lexvay.rule.source.profile.UtahFixtures;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The monitor follows the version of a Code section in force (RG-3c, D-806): the stable address is a shell that names
 * the file holding the text, a job of its own reads that file, and a new version is observed as a change. Pages are
 * synthetic and the test fetcher opens no connection.
 */
class UtahVersionFollowTest extends AbstractRuleSourceTest {

    private static final String SHELL = "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.html";
    private static final String FIRST = "C58-60-S405_2099010120990701";
    private static final String SECOND = "C58-60-S405_2099070120991231";

    @Autowired RuleSourceService service;

    private static String file(String version) {
        return "https://le.utah.gov/xcode/Title58/Chapter60/" + version + ".html";
    }

    private static String shellNaming(String version) {
        return UtahFixtures.html("code-shell.html").replace(FIRST, version);
    }

    private UUID sourceAtTheShell() {
        UUID id = inTenant(() -> service.register(new CreateRuleSourceRequest("UT", LICENSE, "Synthetic section", SHELL, 24)));
        Map<String, Object> body = governanceBody();
        body.put("authorityClass", "STATUTE");
        body.put("allowedHosts", List.of("le.utah.gov"));
        body.put("allowedPathPrefixes", List.of("/xcode/Title58/Chapter60/"));
        body.put("expectedIdentifiers", List.of("58-60-405"));
        body.put("operativeMarker", "(1)");
        body.put("minOperativeChars", 100);
        body.put("accessStatus", "UNREVIEWED");
        assertThat(putGovernance(id, body)).hasStatus(200);
        return id;
    }

    /** The job the shell's check queued, which reads the file; it is the newest job of the source. */
    private Job followUp(UUID sourceId) {
        Job job = inTenant(() -> jobs.latest(JobType.CHECK_RULE_SOURCE, sourceId)).orElseThrow();
        assertThat(job.status()).isEqualTo(JobStatus.QUEUED);
        return job;
    }

    /** The check of the shell, then the job it queued; returns the check that job recorded. */
    private Map<String, Object> checkShellAndFile(UUID sourceId) {
        checkNow(sourceId);
        run(followUp(sourceId).id());
        return latestCheck(sourceId);
    }

    @Test
    void theShellQueuesAJobForTheFileInForceAndTheFileIsTheCheck() {
        UUID id = sourceAtTheShell();
        fetcher.html(SHELL, shellNaming(FIRST)).html(file(FIRST), UtahFixtures.html("code-section.html"));

        checkNow(id);

        assertThat(checkCount(id)).as("the shell says nothing about the law, so no check is recorded for it").isZero();
        assertThat(auditActions(id)).contains("RULE_SOURCE_VERSION_FOLLOWED");
        Job followUp = followUp(id);
        assertThat(followUp.payload()).contains(file(FIRST));
        assertThat(fetcher.requested()).as("only the shell so far").contains(URI.create(SHELL)).doesNotContain(URI.create(file(FIRST)));

        run(followUp.id());

        var check = latestCheck(id);
        assertThat(check).containsEntry("outcome", "CHANGED").containsEntry("http_status", 200);
        assertThat((String) check.get("detail")).contains("Source version label: 2099010120990701");
        assertThat(fetcher.requested().stream().filter(u -> !u.getPath().equals("/robots.txt")).toList())
                .containsExactly(URI.create(SHELL), URI.create(file(FIRST)));
        assertThat(ruleVersion(check.get("rule_version_id")).get("source_url")).as("the draft names the stable address").isEqualTo(SHELL);
        assertThat(source(id).get("last_content_hash")).isNotNull();
    }

    @Test
    void theSameVersionAgainIsUnchangedAndANewVersionIsAChange() {
        UUID id = sourceAtTheShell();
        fetcher.html(SHELL, shellNaming(FIRST)).html(file(FIRST), UtahFixtures.html("code-section.html"));
        assertThat(checkShellAndFile(id)).containsEntry("outcome", "CHANGED");

        assertThat(checkShellAndFile(id)).as("the shell still names the version already read").containsEntry("outcome", "UNCHANGED");

        String amended = UtahFixtures.html("code-section.html").replace("1000 synthetic hours", "1500 synthetic hours");
        fetcher.html(SHELL, shellNaming(SECOND)).html(file(SECOND), amended);
        var changed = checkShellAndFile(id);

        assertThat(changed).as("a draft waits, so the new version is kept behind it").containsEntry("outcome", "CHANGED_QUEUED");
        assertThat((String) changed.get("detail")).contains("Source version label: 2099070120991231");
        assertThat(fetcher.requested()).contains(URI.create(file(SECOND)));
    }

    @Test
    void theFileIsAskedWithoutConditionsAndNoValidatorOfItIsKept() {
        UUID id = sourceAtTheShell();
        fetcher.conditionalHtml(SHELL, "\"shell-1\"", "Wed, 01 Jan 2098 00:00:00 GMT", shellNaming(FIRST))
                .conditionalHtml(file(FIRST), "\"file-1\"", "Thu, 02 Jan 2098 00:00:00 GMT", UtahFixtures.html("code-section.html"));
        checkShellAndFile(id);

        checkShellAndFile(id);

        assertThat(fetcher.requests()).filteredOn(request -> request.url().getPath().endsWith(".html"))
                .allSatisfy(request -> assertThat(request.validators()).isEqualTo(Validators.NONE));
        assertThat(inTenant(() -> jdbc.sql("SELECT last_etag FROM rule_source WHERE id = :id").param("id", id).query(String.class).optional()))
                .as("a validator of the file would make the next request for the shell answer 304 and hide a new version").isEmpty();
        assertThat(latestCheck(id)).containsEntry("outcome", "UNCHANGED");
    }

    @Test
    void aShellThatNamesNoFileIsSuspectNeverUnchanged() {
        UUID id = sourceAtTheShell();
        fetcher.html(SHELL, shellNaming(FIRST)).html(file(FIRST), UtahFixtures.html("code-section.html"));
        checkShellAndFile(id);
        String baseline = (String) source(id).get("last_content_hash");

        fetcher.html(SHELL, shellNaming(FIRST).replace("versionDefault=", "defaultVersionNow="));
        checkNow(id);

        assertThat(latestCheck(id)).containsEntry("outcome", "SUSPECT_CONTENT");
        assertThat((String) latestCheck(id).get("detail")).contains("marker \"(1)\"");
        assertThat(source(id)).containsEntry("last_content_hash", baseline);
    }

    @Test
    void theFileIsAskedWithTheScopeOfTheSourceSoEveryHopMustStayWhereAPersonAllowedIt() {
        UUID id = sourceAtTheShell();
        fetcher.html(SHELL, shellNaming(FIRST)).html(file(FIRST), UtahFixtures.html("code-section.html"));

        checkShellAndFile(id);

        FetchScope scope = new FetchScope(List.of("le.utah.gov"), List.of("/xcode/Title58/Chapter60/"));
        assertThat(fetcher.requests()).filteredOn(request -> request.url().getPath().endsWith(".html"))
                .extracting(HttpFetcher.FetchRequest::url, HttpFetcher.FetchRequest::scope)
                .containsExactly(tuple(URI.create(SHELL), scope),
                        tuple(URI.create(file(FIRST)), scope));
    }

    @Test
    void aSourceAtTheVersionFileItselfIsReadAsBefore() {
        UUID id = inTenant(() -> service.register(new CreateRuleSourceRequest("UT", LICENSE, "Synthetic version", file(FIRST), 24)));
        Map<String, Object> body = governanceBody();
        body.put("allowedHosts", List.of("le.utah.gov"));
        body.put("accessStatus", "UNREVIEWED");
        assertThat(putGovernance(id, body)).hasStatus(200);
        fetcher.html(file(FIRST), UtahFixtures.html("code-section.html"));

        checkNow(id);

        assertThat(latestCheck(id)).containsEntry("outcome", "CHANGED");
        assertThat(auditActions(id)).doesNotContain("RULE_SOURCE_VERSION_FOLLOWED");
    }
}
