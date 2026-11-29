package com.lexvay.rule.source;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.lexvay.auth.LexvayUser;
import com.lexvay.common.TenantContext;
import com.lexvay.common.TestTenants;
import com.lexvay.document.DocumentService;
import com.lexvay.tenant.DataMode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Importing the registry of the Utah pathway (RG-3, D-581). The file holds addresses and governance only; the import
 * creates sources nobody has reviewed, queues nothing, asks no host, and is refused for a demo organisation.
 */
class RuleSourceImportTest extends AbstractRuleSourceTest {

    private static final Path REGISTRY = Path.of("..", "seed", "real", "utah-cmhc", "sources.json");

    @Autowired RuleSourceRepository sources;

    private TestTenants.TenantWithUsers live;
    private byte[] file;

    @BeforeEach
    void setUp() throws IOException {
        live = tenants.create("import-live", DataMode.LIVE);
        file = Files.readAllBytes(REGISTRY);
    }

    private MvcTestResult importAs(LexvayUser actor, byte[] body) {
        return mvc.post().uri("/api/v1/rule-sources/import").with(user(actor)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body).exchange();
    }

    private <T> T inLive(Supplier<T> action) {
        return TenantContext.runAs(live.tenantId(), action);
    }

    private List<Map<String, Object>> importedSources() {
        return inLive(() -> jdbc.sql("SELECT id, label, url, authority_class, CAST(allowed_hosts AS text) AS allowed_hosts, "
                + "CAST(allowed_path_prefixes AS text) AS allowed_path_prefixes, CAST(expected_identifiers AS text) AS expected_identifiers, "
                + "access_status, access_note, operative_marker, min_operative_chars, active FROM rule_source ORDER BY label").query().listOfRows());
    }

    /** The registry file with one change, as bytes. */
    private byte[] changed(Consumer<ObjectNode> change) {
        ObjectNode root = (ObjectNode) json.readTree(file);
        change.accept(root);
        return json.writeValueAsBytes(root);
    }

    private ObjectNode firstSource(ObjectNode root) {
        return (ObjectNode) root.get("sources").get(0);
    }

    @Test
    void theRegistryCreatesNineUnreviewedSourcesAndTheAuditNamesTheCountAndTheFilesHash() {
        var result = importAs(live.admin(), file);

        assertThat(result).hasStatus(200);
        JsonNode answer = body(result);
        String sha256 = DocumentService.sha256(file);
        assertThat(answer.get("imported").asInt()).isEqualTo(9);
        assertThat(answer.get("alreadyMonitored").asInt()).isZero();
        assertThat(answer.get("sha256").asString()).isEqualTo(sha256);

        List<Map<String, Object>> created = importedSources();
        assertThat(created).hasSize(9);
        assertThat(created).extracting(row -> row.get("authority_class")).containsExactlyInAnyOrder("STATUTE", "STATUTE", "STATUTE", "STATUTE", "REGISTER", "REGISTER", "REGISTER", "BOARD_GUIDANCE", "FEDERAL");
        assertThat(created).allSatisfy(row -> {
            assertThat(row.get("access_status")).isEqualTo("UNREVIEWED");
            assertThat((String) row.get("access_note")).contains("2026-11-28").contains("robots.txt").containsPattern("Recommended: (PERMITTED|RESTRICTED)")
                    .contains("DOM-1").contains("Provenance: ");
        });
        Map<String, Object> statute = created.stream().filter(row -> row.get("label").equals("Utah Code section 58-60-405")).findFirst().orElseThrow();
        assertThat(statute.get("url")).as("the stable address, which the monitor follows to the version in force (RG-3c)")
                .isEqualTo("https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.html");
        assertThat(statute).containsEntry("allowed_hosts", "{le.utah.gov}").containsEntry("expected_identifiers", "{58-60-405}")
                .containsEntry("allowed_path_prefixes", "{/xcode/Title58/Chapter60/}")
                .containsEntry("operative_marker", "(1)").containsEntry("min_operative_chars", 1500);
        assertThat(created).filteredOn(row -> row.get("authority_class").equals("STATUTE")).extracting(row -> row.get("label"))
                .containsExactlyInAnyOrder("Utah Code section 58-60-102", "Utah Code section 58-60-106", "Utah Code section 58-60-117",
                        "Utah Code section 58-60-405");
        assertThat(created).filteredOn(row -> row.get("authority_class").equals("FEDERAL")).singleElement()
                .satisfies(federal -> assertThat((String) federal.get("access_note")).contains("Recommended: RESTRICTED").contains("unblock.federalregister.gov"));
        assertThat(created).filteredOn(row -> !row.get("authority_class").equals("FEDERAL")).allSatisfy(row -> {
            assertThat(row.get("operative_marker")).as("what each source's operative text shows, from the pages read").isNotNull();
            assertThat(row.get("min_operative_chars")).isNotNull();
        });

        var entry = inLive(() -> audit.forEntity(live.tenantId())).stream().filter(e -> e.action().equals("RULE_SOURCES_IMPORTED")).findFirst().orElseThrow();
        assertThat(entry.detail()).containsEntry("registry", "utah-cmhc").containsEntry("count", 9).containsEntry("sha256", sha256);
        assertThat(created).allSatisfy(row -> assertThat(inLive(() -> audit.forEntity((UUID) row.get("id"))))
                .extracting(e -> e.action()).contains("RULE_SOURCE_CREATED"));
    }

    @Test
    void anImportAsksNoHostAndQueuesNoCheck() {
        assertThat(importAs(live.admin(), file)).hasStatus(200);

        assertThat(fetcher.requested()).as("no host was resolved or fetched, not even for robots.txt").isEmpty();
        assertThat(inLive(() -> jdbc.sql("SELECT count(*) FROM job WHERE type = 'CHECK_RULE_SOURCE'").query(Long.class).single())).isZero();
        assertThat(inLive(() -> jdbc.sql("SELECT count(*) FROM rule_source_check").query(Long.class).single())).isZero();
    }

    @Test
    void theSchedulerSkipsTheImportedSourcesBecauseNobodyHasPermittedThem() {
        assertThat(importAs(live.admin(), file)).hasStatus(200);
        Set<UUID> imported = importedSources().stream().map(row -> (UUID) row.get("id")).collect(Collectors.toSet());

        sources.enqueueDue();

        assertThat(inLive(() -> jdbc.sql("SELECT entity_id FROM job WHERE type = 'CHECK_RULE_SOURCE'").query(UUID.class).set()))
                .doesNotContainAnyElementsOf(imported);
    }

    @Test
    void aSecondImportChangesNothingAndNeverUndoesAReview() {
        assertThat(importAs(live.admin(), file)).hasStatus(200);
        Map<String, Object> reviewed = importedSources().stream().filter(row -> row.get("authority_class").equals("BOARD_GUIDANCE")).findFirst().orElseThrow();
        Map<String, Object> restriction = Map.of("authorityClass", "BOARD_GUIDANCE", "allowedHosts", List.of("commerce.utah.gov"),
                "allowedPathPrefixes", List.of("/dopl/"), "expectedIdentifiers", List.of("Clinical Mental Health Counselor"),
                "accessStatus", "RESTRICTED", "accessNote", "Reviewed by the test: the terms forbid automated requests.");
        assertThat(mvc.put().uri("/api/v1/rule-sources/" + reviewed.get("id") + "/governance").with(user(live.admin())).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(restriction)).exchange()).hasStatus(200);
        List<Map<String, Object>> before = importedSources();

        var result = importAs(live.admin(), file);

        assertThat(result).hasStatus(200);
        assertThat(body(result).get("imported").asInt()).isZero();
        assertThat(body(result).get("alreadyMonitored").asInt()).isEqualTo(9);
        assertThat(importedSources()).as("not one row changed, the reviewed source is still restricted").isEqualTo(before);
        assertThat(importedSources().stream().filter(row -> row.get("id").equals(reviewed.get("id"))).findFirst().orElseThrow())
                .containsEntry("access_status", "RESTRICTED");
        var imports = inLive(() -> audit.forEntity(live.tenantId())).stream().filter(e -> e.action().equals("RULE_SOURCES_IMPORTED")).toList();
        assertThat(imports).extracting(e -> e.detail().get("count")).containsExactlyInAnyOrder(9, 0);
    }

    @Test
    void aDemoOrganisationIsRefusedAndNothingIsCreatedOrAudited() {
        var result = importAs(t.admin(), file);

        assertThat(result).hasStatus(409);
        assertThat(inTenant(() -> jdbc.sql("SELECT count(*) FROM rule_source").query(Long.class).single())).isZero();
        assertThat(inTenant(() -> audit.forEntity(t.tenantId())).stream().map(e -> e.action())).doesNotContain("RULE_SOURCES_IMPORTED");
    }

    @Test
    void onlyAnAdministratorImports() {
        assertThat(importAs(live.reviewer(), file)).hasStatus(403);
        assertThat(importAs(live.signer(), file)).hasStatus(403);
        assertThat(importedSources()).isEmpty();
    }

    @Test
    void aFileThatSaysAccessIsPermittedIsRefused() {
        var result = importAs(live.admin(), changed(root -> firstSource(root).put("accessStatus", "PERMITTED")));

        assertThat(result).hasStatus(400);
        assertThat(result).bodyText().contains("must be UNREVIEWED");
        assertThat(importedSources()).isEmpty();
    }

    @Test
    void aSourceWhoseAddressIsOutsideItsAllowedHostsOrWithoutProvenanceIsRefused() {
        assertThat(importAs(live.admin(), changed(root -> firstSource(root).putArray("allowedHosts").add("other.example.test"))))
                .hasStatus(400);
        assertThat(importAs(live.admin(), changed(root -> firstSource(root).remove("provenance")))).hasStatus(400);
        assertThat(importAs(live.admin(), changed(root -> firstSource(root).put("accessNote", " ")))).hasStatus(400);
        assertThat(importAs(live.admin(), changed(root -> firstSource(root).putArray("allowedPathPrefixes").add("/elsewhere/")))).hasStatus(400);
        assertThat(importedSources()).isEmpty();
    }

    @Test
    void oneBadSourceRefusesTheWholeFileAndATenantKeepsNoneOfIt() {
        byte[] oneBad = changed(root -> {
            ArrayNode list = (ArrayNode) root.get("sources");
            ObjectNode copy = ((ObjectNode) list.get(0)).deepCopy();
            copy.put("jurisdictionCode", "ZZ");
            copy.put("url", "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S406.html");
            list.add(copy);
        });

        var result = importAs(live.admin(), oneBad);

        assertThat(result).hasStatus(400);
        assertThat(result).bodyText().contains("Unknown jurisdiction code: ZZ");
        assertThat(importedSources()).as("the nine good ones were rolled back with it").isEmpty();
    }

    @Test
    void aValueTheDatabaseCannotStoreIsABadRequestAndLeavesNothing() {
        var result = importAs(live.admin(), changed(root -> firstSource(root).put("label", "a\u0000b")));

        assertThat(result).hasStatus(400);
        assertThat(importedSources()).isEmpty();
    }

    @Test
    void aFileThatIsNotARegistryOrIsTooLargeIsRefused() {
        assertThat(importAs(live.admin(), "{not json".getBytes(StandardCharsets.UTF_8))).hasStatus(400);
        assertThat(importAs(live.admin(), "{\"registry\":\"x\",\"sources\":[]}".getBytes(StandardCharsets.UTF_8))).hasStatus(400);
        assertThat(importAs(live.admin(), "{\"sources\":[]}".getBytes(StandardCharsets.UTF_8))).hasStatus(400);
        assertThat(importAs(live.admin(), new byte[RuleSourceImportService.MAX_FILE_BYTES + 1])).hasStatus(400);
    }

    /** SEC-4: the file size is checked after the body is read, so the body itself is bounded first, for this endpoint and every other. */
    @Test
    void aBodyBeyondTheRequestLimitIsRefusedBeforeAnythingReadsIt() {
        assertThat(importAs(live.admin(), new byte[3 * 1024 * 1024])).hasStatus(413);
        assertThat(inLive(() -> jdbc.sql("SELECT count(*) FROM rule_source").query(Long.class).single())).as("nothing was imported").isZero();
    }

    @Test
    void theCommittedRegistryHoldsAddressesAndGovernanceButNoRuleText() {
        JsonNode root = json.readTree(file);
        List<String> allowedFields = List.of("jurisdictionCode", "licenseType", "label", "url", "checkIntervalHours", "authorityClass",
                "allowedHosts", "allowedPathPrefixes", "expectedIdentifiers", "accessStatus", "accessNote", "provenance");
        List<String> optionalFields = List.of("operativeMarker", "minOperativeChars");

        assertThat(root.propertyNames()).containsExactlyInAnyOrder("registry", "sources");
        for (JsonNode source : root.get("sources")) {
            assertThat(source.propertyNames()).containsAll(allowedFields).isSubsetOf(Stream.concat(allowedFields.stream(), optionalFields.stream()).toList());
            assertThat(source.get("accessStatus").asString()).isEqualTo("UNREVIEWED");
            assertThat(source.get("accessNote").asString()).contains("2026-11-28").contains("DOM-1");
            assertThat(source.get("provenance").asString()).as("a note on where an address came from").hasSizeLessThan(1000);
        }
        assertThat(file.length).as("a registry is a short list of addresses and the notes on them").isLessThan(16 * 1024);
    }
}
