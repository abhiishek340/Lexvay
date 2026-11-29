package com.lexvay.rule.source;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.assessment.AbstractAssessmentTest;
import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.audit.AuditRepository;
import com.lexvay.common.DatabaseAccess;
import com.lexvay.common.TenantContext;
import com.lexvay.job.JobRepository;
import com.lexvay.job.JobStatus;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** Fixtures for rule source tests: a tenant, the scripted fetcher, and helpers that read the tables the API hides. */
abstract class AbstractRuleSourceTest extends AbstractAssessmentTest {

    static final String LICENSE = AssessmentFixtures.LICENSE;

    @Autowired protected FakeHttpFetcher fetcher;
    @Autowired protected JdbcClient jdbc;
    /** What the SECURITY DEFINER functions can read and write: the job queue across tenants and the host rows (SEC-5). */
    @Autowired protected DatabaseAccess access;
    @Autowired protected JobRepository jobs;
    @Autowired protected AuditRepository audit;
    @Autowired protected TransactionTemplate transaction;

    /** The fetcher and the hosts are shared by every test of the database, so what one test scripted, asked, cached or reserved must not reach the next. */
    @BeforeEach
    void forgetEverythingAboutHosts() {
        fetcher.reset();
        forgetHostRows();
    }

    /** Empties what is remembered about hosts: when each was last asked and its cached robots.txt. */
    protected void forgetHostRows() {
        access.owner().sql("TRUNCATE source_host_fetch").update();
    }

    /** A URL no other test uses, because the fetcher is shared. */
    protected static String newUrl(String extension) {
        return "https://" + FakeHostResolver.PUBLIC_HOST + "/" + UUID.randomUUID() + "." + extension;
    }

    /** Records that a person reviewed the source's terms and robots.txt and allowed it to be fetched on a schedule. */
    protected void permit(UUID sourceId) {
        setAccess(sourceId, "PERMITTED");
    }

    protected void setAccess(UUID sourceId, String status) {
        inTenant(() -> jdbc.sql("UPDATE rule_source SET access_status = :status WHERE id = :id").param("status", status)
                .param("id", sourceId).update());
    }

    /** The governance a test starts from, for a source on {@link FakeHostResolver#PUBLIC_HOST}: permitted, nothing else restricted. */
    protected static Map<String, Object> governanceBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authorityClass", "ADMIN_RULE");
        body.put("allowedHosts", List.of(FakeHostResolver.PUBLIC_HOST));
        body.put("allowedPathPrefixes", List.of());
        body.put("expectedIdentifiers", List.of());
        body.put("accessStatus", "PERMITTED");
        body.put("accessNote", "Terms and robots.txt read; fetching is allowed.");
        body.put("ownerUserId", null);
        return body;
    }

    protected MvcTestResult putGovernance(UUID sourceId, Map<String, Object> body) {
        return mvc.put().uri("/api/v1/rule-sources/" + sourceId + "/governance").with(user(t.admin())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    /** Changes the governance of a source through the API, starting from {@link #governanceBody()}. */
    protected void govern(UUID sourceId, Consumer<Map<String, Object>> change) {
        Map<String, Object> body = governanceBody();
        change.accept(body);
        assertThat(putGovernance(sourceId, body)).hasStatus(200);
    }

    protected static String today() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    protected static String page(String... paragraphs) {
        StringBuilder html = new StringBuilder("<!doctype html><html><head><title>Board</title></head><body><nav>Menu</nav>");
        for (String paragraph : paragraphs) {
            html.append("<p>").append(paragraph).append("</p>");
        }
        return html.append("<footer>Board of Examiners</footer></body></html>").toString();
    }

    protected MvcTestResult post(String uri, Object body) {
        return mvc.post().uri(uri).with(user(t.admin())).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)).exchange();
    }

    protected Map<String, Object> sourceBody(String jurisdiction, String url) {
        return Map.of("jurisdictionCode", jurisdiction, "licenseType", LICENSE, "label", "Demo rule source " + jurisdiction,
                "url", url, "checkIntervalHours", 24);
    }

    /** Registers a source through the API; its first check is queued. Returns the id. */
    protected UUID register(String jurisdiction, String url) {
        var result = post("/api/v1/rule-sources", sourceBody(jurisdiction, url));
        assertThat(result).hasStatus(201);
        return UUID.fromString(fx.read(result).get("id").asString());
    }

    /** Asks for a check through the API and returns the queued job. */
    protected UUID requestCheck(UUID sourceId) {
        var result = mvc.post().uri("/api/v1/rule-sources/" + sourceId + "/check").with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(result).hasStatus(202);
        return UUID.fromString(body(result).get("jobId").asString());
    }

    /** Runs queued jobs, oldest first, until the given one is done; later jobs (extraction of a new draft) stay queued. */
    protected void run(UUID jobId) {
        for (int i = 0; i < 10 && inTenant(() -> jobs.findById(jobId)).orElseThrow().status() != JobStatus.DONE; i++) {
            runner.runOne();
        }
        assertThat(inTenant(() -> jobs.findById(jobId)).orElseThrow().status()).isEqualTo(JobStatus.DONE);
    }

    protected void checkNow(UUID sourceId) {
        run(requestCheck(sourceId));
    }

    /** The label of a rule version a check of {@code sourceBody(jurisdiction, ...)} creates. */
    protected static String fetchedLabel(String jurisdiction) {
        return "Demo rule source " + jurisdiction + ", observed " + today();
    }

    protected <T> T inTenant(Supplier<T> action) {
        return TenantContext.runAs(t.tenantId(), action);
    }

    protected Map<String, Object> latestCheck(UUID sourceId) {
        return inTenant(() -> jdbc.sql("SELECT outcome, checked_at, http_status, content_hash, detail, document_id, rule_version_id "
                        + "FROM rule_source_check WHERE rule_source_id = :id ORDER BY checked_at DESC, id DESC LIMIT 1")
                .param("id", sourceId).query().singleRow());
    }

    protected long checkCount(UUID sourceId) {
        return inTenant(() -> jdbc.sql("SELECT count(*) FROM rule_source_check WHERE rule_source_id = :id")
                .param("id", sourceId).query(Long.class).single());
    }

    protected Map<String, Object> source(UUID sourceId) {
        return inTenant(() -> jdbc.sql("SELECT last_checked_at, last_content_hash, active FROM rule_source WHERE id = :id")
                .param("id", sourceId).query().singleRow());
    }

    protected long count(String table) {
        return inTenant(() -> jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single());
    }

    protected Map<String, Object> ruleVersion(Object id) {
        return inTenant(() -> jdbc.sql("SELECT supersedes_id, requirements_approved_at, source_url, label, effective_from, legal_status, "
                        + "dates_basis, observed_at, document_id FROM rule_version WHERE id = :id").param("id", id).query().singleRow());
    }

    protected List<String> auditActions(UUID entityId) {
        return inTenant(() -> audit.forEntity(entityId)).stream().map(e -> e.action()).toList();
    }

    protected JsonNode body(MvcTestResult result) {
        return fx.read(result);
    }

    /** Gives the extraction of a rule version made from a source a scripted answer, so its job can run. */
    protected void scriptExtraction(String label) {
        fake.script("EXTRACT:" + label, fx.requirements("CA", List.of(AssessmentFixtures.subject("Ethics", "coursework in professional ethics"))));
    }

    /**
     * Runs extraction of a version made by a check, has the reviewer record that it is in force from {@code effectiveFrom}
     * (a monitored draft has no dates of its own), and approves it, as a person would.
     */
    protected void extractAndApprove(UUID ruleVersionId, String label, LocalDate effectiveFrom) {
        scriptExtraction(label);
        runner.runPending();
        var recorded = mvc.post().uri("/api/v1/rule-versions/" + ruleVersionId + "/status").with(user(t.reviewer())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("legalStatus", "IN_FORCE",
                        "effectiveFrom", effectiveFrom.toString(), "datesBasis", "Fictional test data")))
                .exchange();
        assertThat(recorded).hasStatus(200);
        var approved = mvc.post().uri("/api/v1/rule-versions/" + ruleVersionId + "/requirements/approve")
                .with(user(t.reviewer())).with(csrf()).exchange();
        assertThat(approved).hasStatus(200);
    }
}
