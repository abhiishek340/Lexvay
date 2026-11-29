package com.lexvay.common;

import static com.lexvay.common.TestCsrf.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import com.lexvay.assessment.AssessmentFixtures;
import com.lexvay.job.JobRunner;
import com.lexvay.llm.FakeLlmClient;
import com.lexvay.llm.LlmClient;
import com.lexvay.review.ReviewFixtures;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Every endpoint, hit with malformed input (D-096): a path id that is not a UUID, a missing field, an
 * oversized string, an unknown enum value, a control character the database cannot store. Each must answer a
 * 4xx problem detail and never a 500. {@link #everyEndpointHasARow} fails when an endpoint is added without
 * a row here, so new endpoints cannot skip input validation.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InputValidationTableTest extends AbstractDatabaseTest {

    private static final String ID = "7d1f0c2e-5b7a-4c1e-9d3a-0a1b2c3d4e5f";
    /** Placeholders for records that exist, so that validation deeper than the controller is reached too. */
    private static final String PROGRAM = "{program}";
    private static final String DOCUMENT = "{document}";
    private static final String RULE = "{rule}";
    private static final String MAPPING = "{mapping}";
    private static final String REQUESTED_MAPPING = "{requestedMapping}";
    private static final String BAD_ID = "not-a-uuid";
    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    private enum As { ADMIN, SIGNER, ANONYMOUS }

    /**
     * One malformed request. {@code endpoint} is the handler mapping it exercises, in the same
     * "METHOD /pattern" form {@code Rule9_AuditCoverageTest} uses; filter endpoints (login) use their path.
     */
    private record Row(String name, String endpoint, HttpMethod method, String uri, String body, String contentType,
                       int expectedStatus, As as) {

        @Override
        public String toString() {
            return name;
        }
    }

    private static final ObjectMapper MAPPER = tools.jackson.databind.json.JsonMapper.builder().build();

    @Autowired MockMvcTester mvc;
    @Autowired TestTenants tenants;
    @Autowired ObjectMapper json;
    @Autowired JobRunner runner;
    @Autowired LlmClient llm;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping;

    TestTenants.TenantWithUsers t;
    Map<String, String> existing;

    @BeforeAll
    void createRecords() throws Exception {
        t = tenants.create("validation");
        var fx = new AssessmentFixtures(mvc, json, runner, (FakeLlmClient) llm);
        var scenario = new ReviewFixtures(mvc, json, fx).californiaScenario(t, "validation");
        UUID document = fx.document(t, scenario.programId(), "plan.txt", "DEGREE_PLAN", null, "Fictional. Prototype data. Total credits: 60");
        var rule = mvc.post().uri("/api/v1/rule-versions").with(user(t.admin())).with(csrf()).contentType(JSON)
                .content(json(Map.of("jurisdiction", "CA", "licenseType", "L", "label", "Demo rule set validation",
                        "sourceUrl", "https://example.test/rule", "effectiveFrom", "2026-01-01", "legalStatus", "IN_FORCE", "datesBasis", "Fictional test data", "text", "Fictional rule text")))
                .exchange();
        new ReviewFixtures(mvc, json, fx).review(t.reviewer(), scenario.ambiguousMapping(), "EVIDENCE_REQUESTED", "Send the schedule");
        existing = Map.of(PROGRAM, scenario.programId().toString(), DOCUMENT, document.toString(),
                MAPPING, scenario.foundMapping().toString(), REQUESTED_MAPPING, scenario.ambiguousMapping().toString(),
                RULE, fx.read(rule).get("ruleVersionId").asString());
    }

    private String fill(String template) {
        String filled = template;
        for (var entry : existing.entrySet()) {
            filled = filled.replace(entry.getKey(), entry.getValue());
        }
        return filled;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rows")
    void malformedInputIsRefusedWithAProblemDetail(Row row) throws Exception {
        var builder = request(row.method(), java.net.URI.create(fill(row.uri()))).with(csrf());
        switch (row.as()) {
            case ADMIN -> builder.with(user(t.admin()));
            case SIGNER -> builder.with(user(t.signer()));
            case ANONYMOUS -> { }
        }
        if (row.body() != null) {
            builder.contentType(row.contentType()).content(fill(row.body()));
        }
        var result = mvc.perform(builder);

        assertThat(result.getResponse().getStatus()).as("%s", row.name()).isEqualTo(row.expectedStatus());
        if (row.expectedStatus() >= 400) {
            assertThat(result.getResponse().getContentType()).contains("application/problem+json");
            JsonNode problem = MAPPER.readTree(result.getResponse().getContentAsString());
            assertThat(problem.get("status").asInt()).isEqualTo(row.expectedStatus());
            assertThat(problem.get("detail").asString()).isNotBlank();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multipartRows")
    void malformedUploadIsRefusedWithAProblemDetail(String name, String uri, Map<String, String> params,
                                                    MockMultipartFile file, int expectedStatus) throws Exception {
        var builder = multipart(java.net.URI.create(fill(uri)));
        if (file != null) {
            builder.file(file);
        }
        params.forEach((key, value) -> builder.param(key, fill(value)));
        var result = mvc.perform(builder.with(user(t.admin())).with(csrf()));

        assertThat(result.getResponse().getStatus()).as(name).isEqualTo(expectedStatus);
        assertThat(result.getResponse().getContentType()).contains("application/problem+json");
    }

    @Test
    void everyEndpointHasARow() {
        Set<String> handled = new TreeSet<>();
        handlerMapping.getHandlerMethods().forEach((info, method) -> {
            for (RequestMethod verb : info.getMethodsCondition().getMethods()) {
                for (var pattern : info.getPathPatternsCondition().getPatterns()) {
                    handled.add(verb + " " + pattern.getPatternString());
                }
            }
        });
        Set<String> covered = new TreeSet<>();
        rows().forEach(row -> covered.add(row.endpoint()));
        covered.add("POST /api/v1/programs/{programId}/documents");
        covered.add("POST /api/v1/reports/check");
        assertThat(covered).containsAll(handled);
    }

    /**
     * Upload and report check rows. Every upload has distinct content, because identical content in a program is a
     * conflict.
     */
    static Stream<Arguments> multipartRows() {
        String upload = "/api/v1/programs/" + PROGRAM + "/documents";
        return Stream.of(
                Arguments.of("upload: program id is not a UUID", "/api/v1/programs/" + BAD_ID + "/documents",
                        Map.of("kind", "SYLLABUS", "attested", "true"), file("a.txt"), 400),
                Arguments.of("upload: file part missing", upload, Map.of("kind", "SYLLABUS", "attested", "true"), null, 400),
                Arguments.of("upload: kind missing", upload, Map.of("attested", "true"), file("b.txt"), 400),
                Arguments.of("upload: unknown kind", upload, Map.of("kind", "NOVEL", "attested", "true"), file("c.txt"), 400),
                Arguments.of("upload: attestation missing", upload, Map.of("kind", "SYLLABUS"), file("e.txt"), 400),
                Arguments.of("upload: attestation is not a boolean", upload, Map.of("kind", "SYLLABUS", "attested", "maybe"), file("f.txt"), 400),
                Arguments.of("upload: attestation refused", upload, Map.of("kind", "SYLLABUS", "attested", "false"), file("g.txt"), 400),
                Arguments.of("upload: course version id is not a UUID", upload,
                        Map.of("kind", "SYLLABUS", "attested", "true", "courseVersionId", BAD_ID), file("d.txt"), 400),
                Arguments.of("upload: oversized file name", upload, Map.of("kind", "SYLLABUS", "attested", "true"),
                        file("a".repeat(300) + ".txt"), 400),
                Arguments.of("upload: control character in file name", upload, Map.of("kind", "SYLLABUS", "attested", "true"),
                        file("a\u0000b.txt"), 400),
                Arguments.of("upload: line break in file name", upload, Map.of("kind", "SYLLABUS", "attested", "true"),
                        file("a\r\nb.txt"), 400),
                Arguments.of("report check: file part missing", "/api/v1/reports/check", Map.of(), null, 400),
                Arguments.of("report check: file is not a PDF", "/api/v1/reports/check", Map.of(), file("report.pdf"), 400),
                Arguments.of("report check: file is empty", "/api/v1/reports/check", Map.of(),
                        new MockMultipartFile("file", "report.pdf", "application/pdf", new byte[0]), 400));
    }

    private static MockMultipartFile file(String filename) {
        return new MockMultipartFile("file", filename, "text/plain", ("content of " + filename).getBytes());
    }

    static List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        BodyRows bodies = new BodyRows(rows);

        // --- authentication (filter endpoints and the session endpoints) ---
        rows.add(row("login: username missing", "POST /api/v1/auth/login", HttpMethod.POST, "/api/v1/auth/login",
                "password=x", MediaType.APPLICATION_FORM_URLENCODED_VALUE, 401));
        rows.add(row("login: control character in username", "POST /api/v1/auth/login", HttpMethod.POST,
                "/api/v1/auth/login", "username=a%00b%40x.test&password=x", MediaType.APPLICATION_FORM_URLENCODED_VALUE, 401));
        rows.add(row("login: oversized password", "POST /api/v1/auth/login", HttpMethod.POST, "/api/v1/auth/login",
                "username=a%40x.test&password=" + "p".repeat(200_000), MediaType.APPLICATION_FORM_URLENCODED_VALUE, 401));
        rows.add(row("session: hostile query parameter is ignored", "GET /api/v1/auth/session", HttpMethod.GET,
                "/api/v1/auth/session?q=%00%ff", null, null, 200));
        rows.add(row("me: hostile query parameter is ignored", "GET /api/v1/auth/me", HttpMethod.GET,
                "/api/v1/auth/me?q=%00%ff", null, null, 200));
        rows.add(row("users: hostile query parameter is ignored", "GET /api/v1/users", HttpMethod.GET,
                "/api/v1/users?q=%00%ff", null, null, 200));

        // --- test-only probe of the logging context (src/test, observability) ---
        rows.add(row("mdc probe: hostile query parameter is ignored", "GET /api/v1/test-support/mdc", HttpMethod.GET,
                "/api/v1/test-support/mdc?q=%00%ff", null, null, 200));

        // --- jurisdictions, jobs, audit ---
        rows.add(row("jurisdictions: hostile query parameter is ignored", "GET /api/v1/jurisdictions", HttpMethod.GET,
                "/api/v1/jurisdictions?q=%00%ff", null, null, 200));
        rows.add(row("job: id is not a UUID", "GET /api/v1/jobs/{id}", HttpMethod.GET, "/api/v1/jobs/" + BAD_ID, null, null, 400));
        rows.add(row("audit: limit is not a number", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?limit=abc", null, null, 400));
        rows.add(row("audit: limit below minimum", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?limit=0", null, null, 400));
        rows.add(row("audit: limit above maximum", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?limit=501", null, null, 400));
        rows.add(row("audit: negative offset", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?offset=-1", null, null, 400));
        rows.add(row("audit: offset overflows an int", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?offset=99999999999", null, null, 400));

        rows.add(row("audit: entity id is not a UUID", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?entityId=" + BAD_ID, null, null, 400));
        rows.add(row("audit: user id is not a UUID", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?userId=" + BAD_ID, null, null, 400));
        rows.add(row("audit: from is not a timestamp", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?from=yesterday", null, null, 400));
        rows.add(row("audit: to is not a timestamp", "GET /api/v1/audit", HttpMethod.GET, "/api/v1/audit?to=%00", null, null, 400));
        rows.add(row("audit: control character in action filter", "GET /api/v1/audit", HttpMethod.GET,
                "/api/v1/audit?action=a%00b", null, null, 400));

        // --- audit export ---
        String exportCsv = "GET /api/v1/audit.csv";
        rows.add(row("audit export: hostile query parameter is ignored", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?q=%00%ff", null, null, 200));
        rows.add(row("audit export: entity id is not a UUID", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?entityId=" + BAD_ID, null, null, 400));
        rows.add(row("audit export: user id is not a UUID", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?userId=" + BAD_ID, null, null, 400));
        rows.add(row("audit export: from is not a timestamp", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?from=yesterday", null, null, 400));
        rows.add(row("audit export: to is not a timestamp", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?to=%00", null, null, 400));
        rows.add(row("audit export: control character in action filter", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?action=a%00b", null, null, 400));
        rows.add(row("audit export: control character in entity type filter", exportCsv, HttpMethod.GET, "/api/v1/audit.csv?entityType=a%00b", null, null, 400));
        rows.add(signerRow("audit export: a signer is refused", exportCsv, HttpMethod.GET, "/api/v1/audit.csv", null, null, 403));
        rows.add(anonymousRow("audit export: no session", exportCsv, HttpMethod.GET, "/api/v1/audit.csv", 401));

        // --- audit trail verification ---
        String verify = "GET /api/v1/audit/verify";
        rows.add(row("audit verify: hostile query parameter is ignored", verify, HttpMethod.GET, "/api/v1/audit/verify?q=%00%ff", null, null, 200));
        rows.add(signerRow("audit verify: a signer is refused", verify, HttpMethod.GET, "/api/v1/audit/verify", null, null, 403));
        rows.add(anonymousRow("audit verify: no session", verify, HttpMethod.GET, "/api/v1/audit/verify", 401));

        // --- user administration ---
        Map<String, Object> newUser = Map.of("email", "new.person@example.test", "displayName", "New Person", "role", "REVIEWER");
        String users = "/api/v1/users";
        String postUser = "POST /api/v1/users";
        bodies.post("users create: email missing", postUser, users, without(newUser, "email"));
        bodies.post("users create: email is not an address", postUser, users, with(newUser, "email", "not-an-address"));
        bodies.post("users create: blank email", postUser, users, with(newUser, "email", "   "));
        bodies.post("users create: oversized email", postUser, users, with(newUser, "email", "a".repeat(250) + "@x.test"));
        bodies.post("users create: control character in email", postUser, users, with(newUser, "email", "a\u0000b@x.test"));
        bodies.post("users create: display name missing", postUser, users, without(newUser, "displayName"));
        bodies.post("users create: blank display name", postUser, users, with(newUser, "displayName", "   "));
        bodies.post("users create: oversized display name", postUser, users, with(newUser, "displayName", "n".repeat(201)));
        bodies.post("users create: control character in display name", postUser, users, with(newUser, "displayName", "a\u0000b"));
        bodies.post("users create: role missing", postUser, users, without(newUser, "role"));
        bodies.post("users create: unknown role", postUser, users, with(newUser, "role", "OWNER"));
        bodies.post("users create: role in lower case", postUser, users, with(newUser, "role", "admin"));
        rows.add(rawJson("users create: body is not JSON", postUser, HttpMethod.POST, users, "{not json", 400));
        rows.add(row("users create: body is not JSON media type", postUser, HttpMethod.POST, users, "email=a%40b.test", MediaType.APPLICATION_FORM_URLENCODED_VALUE, 415));
        rows.add(signerRow("users create: a signer is refused", postUser, HttpMethod.POST, users, json(newUser), JSON, 403));
        String postCode = "POST /api/v1/users/{id}/setup-code";
        rows.add(row("user setup code: id is not a UUID", postCode, HttpMethod.POST, users + "/" + BAD_ID + "/setup-code", null, null, 400));
        rows.add(row("user setup code: unknown user", postCode, HttpMethod.POST, users + "/" + ID + "/setup-code", null, null, 404));
        rows.add(signerRow("user setup code: a signer is refused", postCode, HttpMethod.POST, users + "/" + ID + "/setup-code", null, null, 403));
        String putRole = "PUT /api/v1/users/{id}/role";
        rows.add(row("user role: id is not a UUID", putRole, HttpMethod.PUT, users + "/" + BAD_ID + "/role", json(Map.of("role", "SIGNER")), JSON, 400));
        rows.add(row("user role: unknown user", putRole, HttpMethod.PUT, users + "/" + ID + "/role", json(Map.of("role", "SIGNER")), JSON, 404));
        rows.add(rawJson("user role: role missing", putRole, HttpMethod.PUT, users + "/" + ID + "/role", "{}", 400));
        rows.add(rawJson("user role: role is null", putRole, HttpMethod.PUT, users + "/" + ID + "/role", "{\"role\":null}", 400));
        rows.add(rawJson("user role: unknown role", putRole, HttpMethod.PUT, users + "/" + ID + "/role", "{\"role\":\"OWNER\"}", 400));
        rows.add(rawJson("user role: body is not JSON", putRole, HttpMethod.PUT, users + "/" + ID + "/role", "{not json", 400));
        rows.add(signerRow("user role: a signer is refused", putRole, HttpMethod.PUT, users + "/" + ID + "/role", json(Map.of("role", "SIGNER")), JSON, 403));
        String putUserActive = "PUT /api/v1/users/{id}/active";
        rows.add(row("user active: id is not a UUID", putUserActive, HttpMethod.PUT, users + "/" + BAD_ID + "/active", json(Map.of("active", true)), JSON, 400));
        rows.add(row("user active: unknown user", putUserActive, HttpMethod.PUT, users + "/" + ID + "/active", json(Map.of("active", true)), JSON, 404));
        rows.add(rawJson("user active: flag missing", putUserActive, HttpMethod.PUT, users + "/" + ID + "/active", "{}", 400));
        rows.add(rawJson("user active: flag is not a boolean", putUserActive, HttpMethod.PUT, users + "/" + ID + "/active", "{\"active\":\"maybe\"}", 400));
        rows.add(rawJson("user active: body is not JSON", putUserActive, HttpMethod.PUT, users + "/" + ID + "/active", "{not json", 400));
        rows.add(signerRow("user active: a signer is refused", putUserActive, HttpMethod.PUT, users + "/" + ID + "/active", json(Map.of("active", false)), JSON, 403));

        // --- setting a password (anonymous) ---
        Map<String, Object> setup = Map.of("code", "a-code-nobody-was-given", "password", "a-long-enough-password");
        String postSetup = "POST /api/v1/auth/setup";
        String setupUri = "/api/v1/auth/setup";
        rows.add(anonymousJson("setup: unknown code", postSetup, setupUri, json(setup)));
        rows.add(anonymousJson("setup: code missing", postSetup, setupUri, json(without(setup, "code"))));
        rows.add(anonymousJson("setup: blank code", postSetup, setupUri, json(with(setup, "code", "  "))));
        rows.add(anonymousJson("setup: oversized code", postSetup, setupUri, json(with(setup, "code", "c".repeat(201)))));
        rows.add(anonymousJson("setup: control character in code", postSetup, setupUri, json(with(setup, "code", "a\u0000b"))));
        rows.add(anonymousJson("setup: password missing", postSetup, setupUri, json(without(setup, "password"))));
        rows.add(anonymousJson("setup: oversized password", postSetup, setupUri, json(with(setup, "password", "p".repeat(1001)))));
        rows.add(anonymousJson("setup: control character in password", postSetup, setupUri, json(with(setup, "password", "a\u0000b".repeat(8)))));
        rows.add(anonymousJson("setup: code is not text", postSetup, setupUri, json(with(setup, "code", List.of("a")))));
        rows.add(anonymousJson("setup: body is not JSON", postSetup, setupUri, "{not json"));

        // --- programs ---
        Map<String, Object> program = Map.of("name", "P", "licenseType", "L", "catalogYear", "2026-27", "jurisdictions", List.of("CA"));
        bodies.post("programs: name missing", "POST /api/v1/programs", "/api/v1/programs", without(program, "name"));
        bodies.post("programs: oversized name", "POST /api/v1/programs", "/api/v1/programs", with(program, "name", "n".repeat(201)));
        bodies.post("programs: control character in name", "POST /api/v1/programs", "/api/v1/programs", with(program, "name", "a\u0000b"));
        bodies.post("programs: jurisdiction is not two capital letters", "POST /api/v1/programs", "/api/v1/programs",
                with(program, "jurisdictions", List.of("California")));
        bodies.post("programs: no jurisdictions", "POST /api/v1/programs", "/api/v1/programs", with(program, "jurisdictions", List.of()));
        bodies.post("programs: jurisdictions is not a list", "POST /api/v1/programs", "/api/v1/programs", with(program, "jurisdictions", "CA"));
        rows.add(rawJson("programs: body is not JSON", "POST /api/v1/programs", HttpMethod.POST, "/api/v1/programs", "{not json", 400));
        rows.add(rawJson("programs: body nests deeper than the parser allows", "POST /api/v1/programs", HttpMethod.POST,
                "/api/v1/programs", "[".repeat(5000), 400));
        rows.add(row("programs: body sent as plain text", "POST /api/v1/programs", HttpMethod.POST, "/api/v1/programs",
                "name=P", MediaType.TEXT_PLAIN_VALUE, 415));
        rows.add(row("programs: id is not a UUID", "GET /api/v1/programs/{id}", HttpMethod.GET, "/api/v1/programs/" + BAD_ID, null, null, 400));
        rows.add(row("programs: list ignores a hostile query parameter", "GET /api/v1/programs", HttpMethod.GET,
                "/api/v1/programs?q=%00%ff", null, null, 200));

        // --- courses and course versions ---
        Map<String, Object> course = Map.of("code", "COUN 605", "title", "Ethics", "required", true);
        String courses = "/api/v1/programs/" + ID + "/courses";
        rows.add(row("courses create: program id is not a UUID", "POST /api/v1/programs/{programId}/courses", HttpMethod.POST,
                "/api/v1/programs/" + BAD_ID + "/courses", json(course), JSON, 400));
        bodies.post("courses create: required flag missing", "POST /api/v1/programs/{programId}/courses", courses, without(course, "required"));
        bodies.post("courses create: oversized code", "POST /api/v1/programs/{programId}/courses", courses, with(course, "code", "c".repeat(31)));
        bodies.post("courses create: required flag is not a boolean", "POST /api/v1/programs/{programId}/courses", courses, with(course, "required", "maybe"));
        rows.add(row("courses list: program id is not a UUID", "GET /api/v1/programs/{programId}/courses", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/courses", null, null, 400));
        Map<String, Object> version = Map.of("catalogYear", "2026-27", "required", true);
        String versions = "/api/v1/courses/" + ID + "/versions";
        rows.add(row("course version: course id is not a UUID", "POST /api/v1/courses/{courseId}/versions", HttpMethod.POST,
                "/api/v1/courses/" + BAD_ID + "/versions", json(version), JSON, 400));
        bodies.post("course version: catalog year missing", "POST /api/v1/courses/{courseId}/versions", versions, without(version, "catalogYear"));
        bodies.post("course version: superseded id is not a UUID", "POST /api/v1/courses/{courseId}/versions", versions,
                with(version, "supersedesId", BAD_ID));
        bodies.post("course version: oversized catalog year", "POST /api/v1/courses/{courseId}/versions", versions,
                with(version, "catalogYear", "y".repeat(21)));

        // --- credits of a course version ---
        bodies.post("courses create: credits are negative", "POST /api/v1/programs/{programId}/courses", courses, with(course, "credits", -3));
        bodies.post("courses create: credits are zero", "POST /api/v1/programs/{programId}/courses", courses, with(course, "credits", 0));
        bodies.post("courses create: credits have three decimals", "POST /api/v1/programs/{programId}/courses", courses, with(course, "credits", 3.125));
        bodies.post("courses create: credits are not a number", "POST /api/v1/programs/{programId}/courses", courses, with(course, "credits", "three"));
        bodies.post("courses create: unknown credit unit", "POST /api/v1/programs/{programId}/courses", courses, with(course, "creditUnit", "TRIMESTER"));
        bodies.post("course version: credits are negative", "POST /api/v1/courses/{courseId}/versions", versions, with(version, "credits", -1));
        bodies.post("course version: unknown credit unit", "POST /api/v1/courses/{courseId}/versions", versions, with(version, "creditUnit", "TRIMESTER"));

        // --- graduation paths ---
        String pathwayRead = "GET /api/v1/programs/{programId}/pathway";
        rows.add(row("pathway: program id is not a UUID", pathwayRead, HttpMethod.GET, "/api/v1/programs/" + BAD_ID + "/pathway", null, null, 400));
        rows.add(row("pathway: unknown program is not found", pathwayRead, HttpMethod.GET, "/api/v1/programs/" + ID + "/pathway", null, null, 404));
        rows.add(row("pathway: oversized catalog year", pathwayRead, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/pathway?catalogYear=" + "y".repeat(21), null, null, 400));
        rows.add(row("pathway: control character in catalog year", pathwayRead, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/pathway?catalogYear=a%00b", null, null, 400));
        rows.add(row("pathway: hostile query parameter is ignored", pathwayRead, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/pathway?q=%00%ff", null, null, 200));
        Map<String, Object> group = Map.of("catalogYear", "2026-27", "label", "Electives", "kind", "CHOOSE_COUNT", "minCount", 1, "courseIds", List.of(ID));
        String groups = "/api/v1/programs/" + PROGRAM + "/pathway-groups";
        String postGroup = "POST /api/v1/programs/{programId}/pathway-groups";
        rows.add(row("pathway group: program id is not a UUID", postGroup, HttpMethod.POST, "/api/v1/programs/" + BAD_ID + "/pathway-groups", json(group), JSON, 400));
        rows.add(row("pathway group: unknown program is not found", postGroup, HttpMethod.POST, "/api/v1/programs/" + ID + "/pathway-groups", json(group), JSON, 404));
        rows.add(signerRow("pathway group: a signer is refused", postGroup, HttpMethod.POST, groups, json(group), JSON, 403));
        bodies.post("pathway group: catalog year missing", postGroup, groups, without(group, "catalogYear"));
        bodies.post("pathway group: oversized catalog year", postGroup, groups, with(group, "catalogYear", "y".repeat(21)));
        bodies.post("pathway group: label missing", postGroup, groups, without(group, "label"));
        bodies.post("pathway group: blank label", postGroup, groups, with(group, "label", "   "));
        bodies.post("pathway group: oversized label", postGroup, groups, with(group, "label", "l".repeat(101)));
        bodies.post("pathway group: control character in label", postGroup, groups, with(group, "label", "a\u0000b"));
        bodies.post("pathway group: kind missing", postGroup, groups, without(group, "kind"));
        bodies.post("pathway group: unknown kind", postGroup, groups, with(group, "kind", "CHOOSE_ANY"));
        bodies.post("pathway group: minimum count of zero", postGroup, groups, with(group, "minCount", 0));
        bodies.post("pathway group: minimum count on an all-of group", postGroup, groups, with(group, "kind", "ALL_OF"));
        bodies.post("pathway group: minimum credits on a choose-count group", postGroup, groups, with(group, "minCredits", 6));
        bodies.post("pathway group: negative minimum credits", postGroup, groups,
                with(with(without(group, "minCount"), "kind", "CHOOSE_CREDITS"), "minCredits", -6));
        bodies.post("pathway group: no courses", postGroup, groups, with(group, "courseIds", List.of()));
        bodies.post("pathway group: course id is not a UUID", postGroup, groups, with(group, "courseIds", List.of(BAD_ID)));
        bodies.post("pathway group: course id is null", postGroup, groups, with(group, "courseIds", java.util.Collections.singletonList(null)));
        bodies.post("pathway group: a course of no program", postGroup, groups, group);
        bodies.post("pathway group: citation without a quote", postGroup, groups,
                with(group, "citation", Map.of("documentId", DOCUMENT, "pageNumber", 1)));
        bodies.post("pathway group: citation page zero", postGroup, groups,
                with(group, "citation", Map.of("documentId", DOCUMENT, "pageNumber", 0, "quote", "x")));
        String retire = "POST /api/v1/pathway-groups/{groupId}/retire";
        String retireUri = "/api/v1/pathway-groups/" + ID + "/retire";
        rows.add(row("pathway retire: id is not a UUID", retire, HttpMethod.POST, "/api/v1/pathway-groups/" + BAD_ID + "/retire", json(Map.of("reason", "x")), JSON, 400));
        rows.add(row("pathway retire: unknown group is not found", retire, HttpMethod.POST, retireUri, json(Map.of("reason", "x")), JSON, 404));
        rows.add(rawJson("pathway retire: reason missing", retire, HttpMethod.POST, retireUri, "{}", 400));
        rows.add(rawJson("pathway retire: blank reason", retire, HttpMethod.POST, retireUri, "{\"reason\":\"  \"}", 400));
        rows.add(rawJson("pathway retire: oversized reason", retire, HttpMethod.POST, retireUri, json(Map.of("reason", "r".repeat(501))), 400));
        rows.add(rawJson("pathway retire: body is not JSON", retire, HttpMethod.POST, retireUri, "{not json", 400));
        rows.add(signerRow("pathway retire: a signer is refused", retire, HttpMethod.POST, retireUri, json(Map.of("reason", "x")), JSON, 403));

        // --- catalog proposals and the evidence manifest ---
        String propose = "POST /api/v1/programs/{programId}/catalog-documents/{documentId}/propose";
        rows.add(row("propose: program id is not a UUID", propose, HttpMethod.POST,
                "/api/v1/programs/" + BAD_ID + "/catalog-documents/" + DOCUMENT + "/propose", null, null, 400));
        rows.add(row("propose: document id is not a UUID", propose, HttpMethod.POST,
                "/api/v1/programs/" + PROGRAM + "/catalog-documents/" + BAD_ID + "/propose", null, null, 400));
        rows.add(row("propose: unknown program is not found", propose, HttpMethod.POST,
                "/api/v1/programs/" + ID + "/catalog-documents/" + DOCUMENT + "/propose", null, null, 404));
        rows.add(row("propose: unknown document is not found", propose, HttpMethod.POST,
                "/api/v1/programs/" + PROGRAM + "/catalog-documents/" + ID + "/propose", null, null, 404));
        rows.add(signerRow("propose: a signer is refused", propose, HttpMethod.POST,
                "/api/v1/programs/" + PROGRAM + "/catalog-documents/" + DOCUMENT + "/propose", null, null, 403));
        String proposalList = "GET /api/v1/programs/{programId}/proposals";
        rows.add(row("proposals: program id is not a UUID", proposalList, HttpMethod.GET, "/api/v1/programs/" + BAD_ID + "/proposals", null, null, 400));
        rows.add(row("proposals: unknown program is not found", proposalList, HttpMethod.GET, "/api/v1/programs/" + ID + "/proposals", null, null, 404));
        rows.add(row("proposals: hostile query parameter is ignored", proposalList, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/proposals?q=%00%ff", null, null, 200));
        String decide = "POST /api/v1/proposals/{id}/decision";
        String decideUri = "/api/v1/proposals/" + ID + "/decision";
        rows.add(row("proposal decision: id is not a UUID", decide, HttpMethod.POST, "/api/v1/proposals/" + BAD_ID + "/decision",
                json(Map.of("decision", "ACCEPTED")), JSON, 400));
        rows.add(row("proposal decision: unknown proposal is not found", decide, HttpMethod.POST, decideUri, json(Map.of("decision", "ACCEPTED")), JSON, 404));
        rows.add(rawJson("proposal decision: decision missing", decide, HttpMethod.POST, decideUri, "{}", 400));
        rows.add(rawJson("proposal decision: unknown decision", decide, HttpMethod.POST, decideUri, "{\"decision\":\"MAYBE\"}", 400));
        rows.add(rawJson("proposal decision: oversized reason", decide, HttpMethod.POST, decideUri,
                json(Map.of("decision", "REJECTED", "reason", "r".repeat(501))), 400));
        rows.add(rawJson("proposal decision: unknown credit unit", decide, HttpMethod.POST, decideUri,
                "{\"decision\":\"ACCEPTED\",\"creditUnit\":\"TRIMESTER\"}", 400));
        rows.add(rawJson("proposal decision: body is not JSON", decide, HttpMethod.POST, decideUri, "{not json", 400));
        rows.add(signerRow("proposal decision: a signer is refused", decide, HttpMethod.POST, decideUri, json(Map.of("decision", "ACCEPTED")), JSON, 403));
        String manifest = "GET /api/v1/programs/{programId}/evidence-manifest";
        rows.add(row("evidence manifest: program id is not a UUID", manifest, HttpMethod.GET, "/api/v1/programs/" + BAD_ID + "/evidence-manifest", null, null, 400));
        rows.add(row("evidence manifest: unknown program is not found", manifest, HttpMethod.GET, "/api/v1/programs/" + ID + "/evidence-manifest", null, null, 404));
        rows.add(row("evidence manifest: hostile query parameter is ignored", manifest, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/evidence-manifest?q=%00%ff", null, null, 200));

        // --- program facts ---
        Map<String, Object> fact = Map.of("key", "TOTAL_CREDITS", "value", 60, "documentId", DOCUMENT, "pageNumber", 1, "quote", "Total credits: 60");
        String facts = "/api/v1/programs/" + PROGRAM + "/facts";
        rows.add(row("facts create: program id is not a UUID", "POST /api/v1/programs/{programId}/facts", HttpMethod.POST,
                "/api/v1/programs/" + BAD_ID + "/facts", json(fact), JSON, 400));
        bodies.post("facts create: unknown key", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "key", "SHOE_SIZE"));
        bodies.post("facts create: negative value", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "value", -1));
        bodies.post("facts create: value is not a number", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "value", "sixty"));
        bodies.post("facts create: quote missing", "POST /api/v1/programs/{programId}/facts", facts, without(fact, "quote"));
        bodies.post("facts create: document id is not a UUID", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "documentId", BAD_ID));
        bodies.post("facts create: page number zero", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "pageNumber", 0));
        bodies.post("facts create: control character in quote", "POST /api/v1/programs/{programId}/facts", facts, with(fact, "quote", "a\u0000b"));
        rows.add(row("facts list: program id is not a UUID", "GET /api/v1/programs/{programId}/facts", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/facts", null, null, 400));

        // --- documents ---
        String programDocuments = "GET /api/v1/programs/{programId}/documents";
        rows.add(row("program documents: program id is not a UUID", programDocuments, HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/documents", null, null, 400));
        rows.add(row("program documents: unknown program is not found", programDocuments, HttpMethod.GET,
                "/api/v1/programs/" + ID + "/documents", null, null, 404));
        rows.add(row("document: id is not a UUID", "GET /api/v1/documents/{id}", HttpMethod.GET, "/api/v1/documents/" + BAD_ID, null, null, 400));
        String page = "GET /api/v1/documents/{id}/pages/{pageNumber}";
        rows.add(row("document page: id is not a UUID", page, HttpMethod.GET, "/api/v1/documents/" + BAD_ID + "/pages/1", null, null, 400));
        rows.add(row("document page: page number is not a number", page, HttpMethod.GET, "/api/v1/documents/" + DOCUMENT + "/pages/one", null, null, 400));
        rows.add(row("document page: page number overflows an int", page, HttpMethod.GET,
                "/api/v1/documents/" + DOCUMENT + "/pages/99999999999", null, null, 400));
        rows.add(row("document page: page number zero does not exist", page, HttpMethod.GET, "/api/v1/documents/" + DOCUMENT + "/pages/0", null, null, 404));
        String file = "GET /api/v1/documents/{id}/file";
        rows.add(row("document file: id is not a UUID", file, HttpMethod.GET, "/api/v1/documents/" + BAD_ID + "/file", null, null, 400));
        rows.add(row("document file: unknown id is not found", file, HttpMethod.GET, "/api/v1/documents/" + ID + "/file", null, null, 404));
        rows.add(row("document file: hostile query parameter is ignored", file, HttpMethod.GET,
                "/api/v1/documents/" + DOCUMENT + "/file?q=%00%ff", null, null, 200));

        // --- program overview and assessments of a program ---
        rows.add(row("overview: program id is not a UUID", "GET /api/v1/programs/{programId}/overview", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/overview", null, null, 400));
        rows.add(row("assessments of a program: program id is not a UUID", "GET /api/v1/programs/{programId}/assessments", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/assessments", null, null, 400));

        // --- coverage matrix (F10a) ---
        String coverage = "GET /api/v1/programs/{programId}/coverage";
        rows.add(row("coverage: program id is not a UUID", coverage, HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/coverage?jurisdiction=CA", null, null, 400));
        rows.add(row("coverage: unknown program", coverage, HttpMethod.GET, "/api/v1/programs/" + ID + "/coverage?jurisdiction=CA", null, null, 404));
        rows.add(row("coverage: jurisdiction missing", coverage, HttpMethod.GET, "/api/v1/programs/" + PROGRAM + "/coverage", null, null, 400));
        rows.add(row("coverage: jurisdiction is not two capital letters", coverage, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/coverage?jurisdiction=" + "x".repeat(5000), null, null, 400));
        rows.add(row("coverage: control character in jurisdiction", coverage, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/coverage?jurisdiction=C%00", null, null, 400));
        rows.add(row("coverage: jurisdiction is not a target of the program", coverage, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/coverage?jurisdiction=TX", null, null, 400));
        rows.add(row("coverage: hostile extra parameter is ignored", coverage, HttpMethod.GET,
                "/api/v1/programs/" + PROGRAM + "/coverage?jurisdiction=CA&q=%00%ff", null, null, 200));
        rows.add(anonymousRow("coverage: no session", coverage, HttpMethod.GET, "/api/v1/programs/" + PROGRAM + "/coverage?jurisdiction=CA", 401));

        // --- assessments ---
        rows.add(rawJson("assessment start: date does not exist", "POST /api/v1/programs/{programId}/assessments", HttpMethod.POST,
                "/api/v1/programs/" + PROGRAM + "/assessments", "{\"asOf\":\"2026-13-45\"}", 400));
        rows.add(rawJson("assessment start: date is not a string", "POST /api/v1/programs/{programId}/assessments", HttpMethod.POST,
                "/api/v1/programs/" + PROGRAM + "/assessments", "{\"asOf\":[1]}", 400));
        rows.add(row("assessment start: program id is not a UUID", "POST /api/v1/programs/{programId}/assessments", HttpMethod.POST,
                "/api/v1/programs/" + BAD_ID + "/assessments", null, null, 400));
        rows.add(row("assessment: id is not a UUID", "GET /api/v1/assessments/{id}", HttpMethod.GET, "/api/v1/assessments/" + BAD_ID, null, null, 400));
        rows.add(row("assessment usage: id is not a UUID", "GET /api/v1/assessments/{id}/usage", HttpMethod.GET,
                "/api/v1/assessments/" + BAD_ID + "/usage", null, null, 400));
        rows.add(row("assessment usage: unknown id", "GET /api/v1/assessments/{id}/usage", HttpMethod.GET,
                "/api/v1/assessments/" + ID + "/usage", null, null, 404));
        rows.add(row("assessment mappings: id is not a UUID", "GET /api/v1/assessments/{id}/mappings", HttpMethod.GET,
                "/api/v1/assessments/" + BAD_ID + "/mappings", null, null, 400));
        rows.add(row("assessment mappings: jurisdiction is not two capital letters", "GET /api/v1/assessments/{id}/mappings", HttpMethod.GET,
                "/api/v1/assessments/" + ID + "/mappings?jurisdiction=" + "x".repeat(5000), null, null, 400));

        // --- rule versions ---
        Map<String, Object> rule = Map.of("jurisdiction", "CA", "licenseType", "L", "label", "Demo rule set",
                "sourceUrl", "https://example.test/rule", "effectiveFrom", "2026-01-01", "legalStatus", "IN_FORCE", "datesBasis", "Fictional test data", "text", "Rule text");
        String ruleVersions = "/api/v1/rule-versions";
        bodies.post("rule versions create: text missing", "POST /api/v1/rule-versions", ruleVersions, without(rule, "text"));
        bodies.post("rule versions create: oversized text", "POST /api/v1/rule-versions", ruleVersions, with(rule, "text", "t".repeat(500_001)));
        bodies.post("rule versions create: control character in text", "POST /api/v1/rule-versions", ruleVersions, with(rule, "text", "a\u0000b"));
        bodies.post("rule versions create: oversized label", "POST /api/v1/rule-versions", ruleVersions, with(rule, "label", "l".repeat(201)));
        bodies.post("rule versions create: source URL is not http", "POST /api/v1/rule-versions", ruleVersions, with(rule, "sourceUrl", "javascript:alert(1)"));
        bodies.post("rule versions create: date does not exist", "POST /api/v1/rule-versions", ruleVersions, with(rule, "effectiveFrom", "2026-13-45"));
        bodies.post("rule versions create: superseded id is not a UUID", "POST /api/v1/rule-versions", ruleVersions, with(rule, "supersedesId", BAD_ID));
        bodies.post("rule versions create: unknown jurisdiction code", "POST /api/v1/rule-versions", ruleVersions, with(rule, "jurisdiction", "ZZ"));
        rows.add(row("rule versions list: hostile query parameter is ignored", "GET /api/v1/rule-versions", HttpMethod.GET,
                "/api/v1/rule-versions?q=%00%ff", null, null, 200));
        rows.add(row("rule version: id is not a UUID", "GET /api/v1/rule-versions/{id}", HttpMethod.GET, "/api/v1/rule-versions/" + BAD_ID, null, null, 400));
        rows.add(row("requirements: id is not a UUID", "GET /api/v1/rule-versions/{id}/requirements", HttpMethod.GET,
                "/api/v1/rule-versions/" + BAD_ID + "/requirements", null, null, 400));
        Map<String, Object> requirement = Map.of("ref", "R1", "title", "Title", "text", "Text", "type", "SUBJECT");
        String requirements = "/api/v1/rule-versions/" + RULE + "/requirements";
        String replace = "PUT /api/v1/rule-versions/{id}/requirements";
        rows.add(row("requirements replace: id is not a UUID", replace, HttpMethod.PUT,
                "/api/v1/rule-versions/" + BAD_ID + "/requirements", json(Map.of("requirements", List.of(requirement))), JSON, 400));
        rows.add(rawJson("requirements replace: body is not an object", replace, HttpMethod.PUT, requirements, "\"text\"", 400));
        rows.add(rawJson("requirements replace: list missing", replace, HttpMethod.PUT, requirements, "{}", 400));
        rows.add(rawJson("requirements replace: list is a string", replace, HttpMethod.PUT, requirements, "{\"requirements\":\"none\"}", 400));
        rows.add(rawJson("requirements replace: entry is not an object", replace, HttpMethod.PUT, requirements, "{\"requirements\":[1,\"x\",null]}", 400));
        rows.add(rawJson("requirements replace: unknown type", replace, HttpMethod.PUT, requirements,
                json(Map.of("requirements", List.of(with(requirement, "type", "VIBES")))), 400));
        rows.add(rawJson("requirements replace: control character in title", replace, HttpMethod.PUT, requirements,
                json(Map.of("requirements", List.of(with(requirement, "title", "a\u0000b")))), 400));
        rows.add(rawJson("requirements replace: numeric value is not finite", replace, HttpMethod.PUT, requirements,
                "{\"requirements\":[{\"ref\":\"R1\",\"title\":\"T\",\"text\":\"X\",\"type\":\"NUMERIC\","
                        + "\"numeric_field\":\"TOTAL_CREDITS\",\"numeric_operator\":\">=\",\"numeric_value\":1e400}]}", 400));
        rows.add(rawJson("requirements replace: oversized text", replace, HttpMethod.PUT, requirements,
                json(Map.of("requirements", List.of(with(requirement, "text", "x".repeat(300_000))))), 400));
        // The legal status and dates of a rule version (RG-1).
        Map<String, Object> status = Map.of("legalStatus", "IN_FORCE", "effectiveFrom", "2026-07-01", "datesBasis", "Fictional notice");
        String recordStatus = "POST /api/v1/rule-versions/{id}/status";
        String statusUri = "/api/v1/rule-versions/" + RULE + "/status";
        rows.add(rawJson("rule status: id is not a UUID", recordStatus, HttpMethod.POST, "/api/v1/rule-versions/" + BAD_ID + "/status", json(status), 400));
        rows.add(rawJson("rule status: unknown id is not found", recordStatus, HttpMethod.POST, "/api/v1/rule-versions/" + ID + "/status", json(status), 404));
        rows.add(rawJson("rule status: status missing", recordStatus, HttpMethod.POST, statusUri, json(without(status, "legalStatus")), 400));
        rows.add(rawJson("rule status: unknown status", recordStatus, HttpMethod.POST, statusUri, json(with(status, "legalStatus", "COMPLIANT")), 400));
        rows.add(rawJson("rule status: status in lower case", recordStatus, HttpMethod.POST, statusUri, json(with(status, "legalStatus", "in_force")), 400));
        rows.add(rawJson("rule status: body is not an object", recordStatus, HttpMethod.POST, statusUri, "\"text\"", 400));
        rows.add(rawJson("rule status: date does not exist", recordStatus, HttpMethod.POST, statusUri, json(with(status, "effectiveFrom", "2026-13-45")), 400));
        rows.add(rawJson("rule status: date is not a string", recordStatus, HttpMethod.POST, statusUri, json(with(status, "effectiveFrom", List.of(1))), 400));
        rows.add(rawJson("rule status: a date without its basis", recordStatus, HttpMethod.POST, statusUri, json(without(status, "datesBasis")), 400));
        rows.add(rawJson("rule status: blank basis", recordStatus, HttpMethod.POST, statusUri, json(with(status, "datesBasis", "   ")), 400));
        rows.add(rawJson("rule status: oversized basis", recordStatus, HttpMethod.POST, statusUri, json(with(status, "datesBasis", "b".repeat(1001))), 400));
        rows.add(rawJson("rule status: control character in basis", recordStatus, HttpMethod.POST, statusUri, json(with(status, "datesBasis", "a\u0000b")), 400));
        rows.add(rawJson("rule status: the end is not after the start", recordStatus, HttpMethod.POST, statusUri,
                json(with(status, "effectiveTo", "2026-07-01")), 400));
        rows.add(row("requirements approve: id is not a UUID", "POST /api/v1/rule-versions/{id}/requirements/approve", HttpMethod.POST,
                "/api/v1/rule-versions/" + BAD_ID + "/requirements/approve", null, null, 400));

        // --- reviews ---
        Map<String, Object> review = Map.of("kind", "ACCEPTED", "note", "Looks right");
        String reviews = "/api/v1/mappings/" + MAPPING + "/reviews";
        String postReview = "POST /api/v1/mappings/{id}/reviews";
        rows.add(row("review history: mapping id is not a UUID", "GET /api/v1/mappings/{id}/reviews", HttpMethod.GET,
                "/api/v1/mappings/" + BAD_ID + "/reviews", null, null, 400));
        rows.add(row("review: mapping id is not a UUID", postReview, HttpMethod.POST, "/api/v1/mappings/" + BAD_ID + "/reviews",
                json(review), JSON, 400));
        bodies.post("review: kind missing", postReview, reviews, without(review, "kind"));
        bodies.post("review: unknown kind", postReview, reviews, with(review, "kind", "APPROVED_BY_VIBES"));
        bodies.post("review: oversized note", postReview, reviews, with(review, "note", "n".repeat(4001)));
        bodies.post("review: control character in note", postReview, reviews, with(review, "note", "a\u0000b"));
        bodies.post("review: note holds a Social Security number", postReview, reviews, with(review, "note", "Maria's number is 123-45-6789"));

        // --- determinations ---
        Map<String, Object> sign = Map.of("jurisdiction", "CA", "outcome", "MEETS");
        String determinations = "/api/v1/programs/" + ID + "/determinations";
        String postDetermination = "POST /api/v1/programs/{programId}/determinations";
        rows.add(signerRow("determination: program id is not a UUID", postDetermination, HttpMethod.POST,
                "/api/v1/programs/" + BAD_ID + "/determinations", json(sign), JSON, 400));
        rows.add(signerRow("determination: outcome missing", postDetermination, HttpMethod.POST, determinations, json(without(sign, "outcome")), JSON, 400));
        rows.add(signerRow("determination: unknown outcome", postDetermination, HttpMethod.POST, determinations, json(with(sign, "outcome", "COMPLIANT")), JSON, 400));
        rows.add(signerRow("determination: jurisdiction is not two capital letters", postDetermination, HttpMethod.POST, determinations,
                json(with(sign, "jurisdiction", "california")), JSON, 400));
        rows.add(signerRow("determination: body missing", postDetermination, HttpMethod.POST, determinations, null, null, 400));
        rows.add(row("determinations list: program id is not a UUID", "GET /api/v1/programs/{programId}/determinations", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/determinations", null, null, 400));

        // --- determination register (F8) ---
        for (String path : List.of("/api/v1/determinations/register", "/api/v1/determinations/register.csv")) {
            String endpoint = "GET " + path;
            String kind = path.endsWith(".csv") ? "register CSV" : "register";
            rows.add(row(kind + ": program id is not a UUID", endpoint, HttpMethod.GET, path + "?programId=" + BAD_ID, null, null, 400));
            rows.add(row(kind + ": unknown outcome", endpoint, HttpMethod.GET, path + "?outcome=COMPLIANT", null, null, 400));
            rows.add(row(kind + ": jurisdiction is not two capital letters", endpoint, HttpMethod.GET, path + "?jurisdiction=california", null, null, 400));
            rows.add(row(kind + ": control character in jurisdiction", endpoint, HttpMethod.GET, path + "?jurisdiction=C%00", null, null, 400));
            rows.add(row(kind + ": current is not a boolean", endpoint, HttpMethod.GET, path + "?current=maybe", null, null, 400));
        }
        rows.add(row("determination lists: program id is not a UUID", "GET /api/v1/programs/{programId}/determination-lists", HttpMethod.GET,
                "/api/v1/programs/" + BAD_ID + "/determination-lists", null, null, 400));
        rows.add(row("determination lists: unknown program", "GET /api/v1/programs/{programId}/determination-lists", HttpMethod.GET,
                "/api/v1/programs/" + ID + "/determination-lists", null, null, 404));

        // --- evidence requests and responses ---
        Map<String, Object> response = Map.of("documentId", DOCUMENT, "pageNumber", 1, "quote", "Total credits: 60", "comment", "Sent");
        String evidence = "/api/v1/mappings/" + REQUESTED_MAPPING + "/evidence-responses";
        String postResponse = "POST /api/v1/mappings/{id}/evidence-responses";
        rows.add(row("evidence response: mapping id is not a UUID", postResponse, HttpMethod.POST,
                "/api/v1/mappings/" + BAD_ID + "/evidence-responses", json(response), JSON, 400));
        bodies.post("evidence response: quote missing", postResponse, evidence, without(response, "quote"));
        bodies.post("evidence response: document id is not a UUID", postResponse, evidence, with(response, "documentId", BAD_ID));
        bodies.post("evidence response: page number zero", postResponse, evidence, with(response, "pageNumber", 0));
        bodies.post("evidence response: oversized comment", postResponse, evidence, with(response, "comment", "c".repeat(4001)));
        bodies.post("evidence response: control character in comment", postResponse, evidence, with(response, "comment", "a\u0000b"));
        bodies.post("evidence response: comment holds a date of birth", postResponse, evidence, with(response, "comment", "Student DOB: 04/12/2001"));
        rows.add(row("evidence responses list: mapping id is not a UUID", "GET /api/v1/mappings/{id}/evidence-responses",
                HttpMethod.GET, "/api/v1/mappings/" + BAD_ID + "/evidence-responses", null, null, 400));
        rows.add(row("evidence requests: program id is not a UUID", "GET /api/v1/programs/{programId}/evidence-requests",
                HttpMethod.GET, "/api/v1/programs/" + BAD_ID + "/evidence-requests", null, null, 400));
        rows.add(row("evidence requests: unknown status", "GET /api/v1/programs/{programId}/evidence-requests",
                HttpMethod.GET, "/api/v1/programs/" + PROGRAM + "/evidence-requests?status=SOMETIMES", null, null, 400));

        // --- privacy screen (PRIV-1) ---
        Map<String, Object> privacy = Map.of("studentIdMasks", List.of("U#######"), "staffEmailDomains", List.of("example.edu"));
        String privacySettings = "/api/v1/privacy/settings";
        String putPrivacy = "PUT /api/v1/privacy/settings";
        rows.add(row("privacy settings: read", "GET /api/v1/privacy/settings", HttpMethod.GET, privacySettings, null, null, 200));
        rows.add(signerRow("privacy settings: a signer is refused the read", "GET /api/v1/privacy/settings", HttpMethod.GET, privacySettings, null, null, 403));
        rows.add(rawJson("privacy settings: masks missing", putPrivacy, HttpMethod.PUT, privacySettings, json(without(privacy, "studentIdMasks")), 400));
        rows.add(rawJson("privacy settings: domains missing", putPrivacy, HttpMethod.PUT, privacySettings, json(without(privacy, "staffEmailDomains")), 400));
        rows.add(rawJson("privacy settings: a mask with too few digits", putPrivacy, HttpMethod.PUT, privacySettings, json(with(privacy, "studentIdMasks", List.of("U##"))), 400));
        rows.add(rawJson("privacy settings: a mask that is a regular expression", putPrivacy, HttpMethod.PUT, privacySettings, json(with(privacy, "studentIdMasks", List.of("(a+)+#####"))), 400));
        rows.add(rawJson("privacy settings: oversized mask", putPrivacy, HttpMethod.PUT, privacySettings, json(with(privacy, "studentIdMasks", List.of("#".repeat(33)))), 400));
        rows.add(rawJson("privacy settings: a domain that is not a domain", putPrivacy, HttpMethod.PUT, privacySettings, json(with(privacy, "staffEmailDomains", List.of("not a domain"))), 400));
        rows.add(rawJson("privacy settings: too many domains", putPrivacy, HttpMethod.PUT, privacySettings,
                json(with(privacy, "staffEmailDomains", java.util.stream.IntStream.range(0, 51).mapToObj(i -> "d" + i + ".edu").toList())), 400));
        rows.add(rawJson("privacy settings: body is not JSON", putPrivacy, HttpMethod.PUT, privacySettings, "{not json", 400));
        rows.add(signerRow("privacy settings: a signer is refused", putPrivacy, HttpMethod.PUT, privacySettings, json(privacy), JSON, 403));
        for (String action : List.of("confirm-clean", "withdraw")) {
            String endpoint = "POST /api/v1/documents/{id}/privacy/" + action;
            rows.add(row("privacy " + action + ": id is not a UUID", endpoint, HttpMethod.POST, "/api/v1/documents/" + BAD_ID + "/privacy/" + action, null, null, 400));
            rows.add(row("privacy " + action + ": unknown document", endpoint, HttpMethod.POST, "/api/v1/documents/" + ID + "/privacy/" + action, null, null, 404));
            rows.add(row("privacy " + action + ": a document the screen does not hold", endpoint, HttpMethod.POST, "/api/v1/documents/" + DOCUMENT + "/privacy/" + action, null, null, 409));
            rows.add(signerRow("privacy " + action + ": a signer is refused", endpoint, HttpMethod.POST, "/api/v1/documents/" + DOCUMENT + "/privacy/" + action, null, null, 403));
        }

        // --- rule version diff ---
        rows.add(row("rule version diff: id is not a UUID", "GET /api/v1/rule-versions/{id}/diff", HttpMethod.GET,
                "/api/v1/rule-versions/" + BAD_ID + "/diff", null, null, 400));
        rows.add(row("rule version diff: compared version is not a UUID", "GET /api/v1/rule-versions/{id}/diff", HttpMethod.GET,
                "/api/v1/rule-versions/" + RULE + "/diff?against=" + BAD_ID, null, null, 400));

        // --- search ---
        String search = "GET /api/v1/programs/{programId}/search";
        String searchUri = "/api/v1/programs/" + PROGRAM + "/search";
        rows.add(row("search: program id is not a UUID", search, HttpMethod.GET, "/api/v1/programs/" + BAD_ID + "/search?q=ethics", null, null, 400));
        rows.add(row("search: query missing", search, HttpMethod.GET, searchUri, null, null, 400));
        rows.add(row("search: query blank", search, HttpMethod.GET, searchUri + "?q=%20%20", null, null, 400));
        rows.add(row("search: oversized query", search, HttpMethod.GET, searchUri + "?q=" + "q".repeat(5000), null, null, 400));
        rows.add(row("search: control character in query", search, HttpMethod.GET, searchUri + "?q=a%00b", null, null, 400));
        rows.add(row("search: limit below minimum", search, HttpMethod.GET, searchUri + "?q=ethics&limit=0", null, null, 400));
        rows.add(row("search: limit is not a number", search, HttpMethod.GET, searchUri + "?q=ethics&limit=many", null, null, 400));
        rows.add(row("search: unknown document kind", search, HttpMethod.GET, searchUri + "?q=ethics&kind=NOVEL", null, null, 400));
        rows.add(row("search: course version id is not a UUID", search, HttpMethod.GET, searchUri + "?q=ethics&courseVersionId=" + BAD_ID, null, null, 400));

        // --- change events ---
        rows.add(row("change events list: hostile query parameter is ignored", "GET /api/v1/change-events", HttpMethod.GET,
                "/api/v1/change-events?q=%00%ff", null, null, 200));
        rows.add(row("change event rerun: id is not a UUID", "POST /api/v1/change-events/{id}/rerun", HttpMethod.POST,
                "/api/v1/change-events/" + BAD_ID + "/rerun", null, null, 400));

        // --- work queue (no input beyond the session) ---
        rows.add(row("work queue: hostile query parameter is ignored", "GET /api/v1/work-queue", HttpMethod.GET,
                "/api/v1/work-queue?q=%00%ff&role=ADMIN", null, null, 200));
        rows.add(anonymousRow("work queue: no session", "GET /api/v1/work-queue", HttpMethod.GET, "/api/v1/work-queue", 401));
        rows.add(row("work queue count: hostile query parameter is ignored", "GET /api/v1/work-queue/count", HttpMethod.GET,
                "/api/v1/work-queue/count?q=%00%ff&role=ADMIN", null, null, 200));
        rows.add(anonymousRow("work queue count: no session", "GET /api/v1/work-queue/count", HttpMethod.GET,
                "/api/v1/work-queue/count", 401));

        // --- rule sources ---
        Map<String, Object> ruleSource = Map.of("jurisdictionCode", "CA", "licenseType", "L", "label", "Demo rule source",
                "url", "https://rules.example.test/rules.pdf", "checkIntervalHours", 24);
        String ruleSources = "/api/v1/rule-sources";
        String postRuleSource = "POST /api/v1/rule-sources";
        bodies.post("rule sources create: jurisdiction is not two capital letters", postRuleSource, ruleSources, with(ruleSource, "jurisdictionCode", "california"));
        bodies.post("rule sources create: unknown jurisdiction code", postRuleSource, ruleSources, with(ruleSource, "jurisdictionCode", "ZZ"));
        bodies.post("rule sources create: license type missing", postRuleSource, ruleSources, without(ruleSource, "licenseType"));
        bodies.post("rule sources create: oversized label", postRuleSource, ruleSources, with(ruleSource, "label", "l".repeat(151)));
        bodies.post("rule sources create: control character in label", postRuleSource, ruleSources, with(ruleSource, "label", "a\u0000b"));
        bodies.post("rule sources create: URL is not http", postRuleSource, ruleSources, with(ruleSource, "url", "ftp://rules.example.test/rules.pdf"));
        bodies.post("rule sources create: URL contains a space", postRuleSource, ruleSources, with(ruleSource, "url", "https://rules.example.test/a b"));
        bodies.post("rule sources create: URL is a loopback address", postRuleSource, ruleSources, with(ruleSource, "url", "http://127.0.0.1/rules"));
        bodies.post("rule sources create: URL is a private address", postRuleSource, ruleSources, with(ruleSource, "url", "http://10.0.0.1/rules"));
        bodies.post("rule sources create: URL is a link-local address", postRuleSource, ruleSources, with(ruleSource, "url", "http://169.254.1.1/rules"));
        bodies.post("rule sources create: URL is an IPv6 loopback address", postRuleSource, ruleSources, with(ruleSource, "url", "http://[::1]/rules"));
        bodies.post("rule sources create: URL host does not resolve", postRuleSource, ruleSources, with(ruleSource, "url", "https://nowhere.example.test/rules"));
        bodies.post("rule sources create: oversized URL", postRuleSource, ruleSources, with(ruleSource, "url", "https://rules.example.test/" + "u".repeat(2000)));
        bodies.post("rule sources create: interval below one hour", postRuleSource, ruleSources, with(ruleSource, "checkIntervalHours", 0));
        bodies.post("rule sources create: interval above thirty days", postRuleSource, ruleSources, with(ruleSource, "checkIntervalHours", 721));
        bodies.post("rule sources create: interval is not a number", postRuleSource, ruleSources, with(ruleSource, "checkIntervalHours", "daily"));
        rows.add(row("rule sources list: hostile query parameter is ignored", "GET /api/v1/rule-sources", HttpMethod.GET,
                ruleSources + "?q=%00%ff", null, null, 200));
        String checksEndpoint = "GET /api/v1/rule-sources/{id}/checks";
        rows.add(row("rule source checks: id is not a UUID", checksEndpoint, HttpMethod.GET, ruleSources + "/" + BAD_ID + "/checks", null, null, 400));
        rows.add(row("rule source checks: limit below minimum", checksEndpoint, HttpMethod.GET, ruleSources + "/" + ID + "/checks?limit=0", null, null, 400));
        rows.add(row("rule source checks: limit above maximum", checksEndpoint, HttpMethod.GET, ruleSources + "/" + ID + "/checks?limit=201", null, null, 400));
        rows.add(row("rule source checks: limit is not a number", checksEndpoint, HttpMethod.GET, ruleSources + "/" + ID + "/checks?limit=many", null, null, 400));
        rows.add(row("rule source check: id is not a UUID", "POST /api/v1/rule-sources/{id}/check", HttpMethod.POST,
                ruleSources + "/" + BAD_ID + "/check", null, null, 400));
        String putActive = "PUT /api/v1/rule-sources/{id}/active";
        rows.add(row("rule source active: id is not a UUID", putActive, HttpMethod.PUT, ruleSources + "/" + BAD_ID + "/active",
                json(Map.of("active", true)), JSON, 400));
        rows.add(rawJson("rule source active: flag missing", putActive, HttpMethod.PUT, ruleSources + "/" + ID + "/active", "{}", 400));
        rows.add(rawJson("rule source active: flag is not a boolean", putActive, HttpMethod.PUT, ruleSources + "/" + ID + "/active",
                "{\"active\":\"maybe\"}", 400));
        rows.add(rawJson("rule source active: body is not JSON", putActive, HttpMethod.PUT, ruleSources + "/" + ID + "/active", "{not json", 400));
        String putGovernance = "PUT /api/v1/rule-sources/{id}/governance";
        String governanceUri = ruleSources + "/" + ID + "/governance";
        Map<String, Object> governance = Map.of("authorityClass", "OTHER", "allowedHosts", List.of("rules.example.test"),
                "allowedPathPrefixes", List.of("/rules/"), "expectedIdentifiers", List.of("R156-60e"), "accessStatus", "UNREVIEWED");
        rows.add(row("rule source governance: id is not a UUID", putGovernance, HttpMethod.PUT, ruleSources + "/" + BAD_ID + "/governance",
                json(governance), JSON, 400));
        rows.add(row("rule source governance: a valid request for a source that does not exist", putGovernance, HttpMethod.PUT, governanceUri,
                json(governance), JSON, 404));
        rows.add(row("rule source governance: unknown authority class", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "authorityClass", "NEWSPAPER")), JSON, 400));
        rows.add(row("rule source governance: authority class missing", putGovernance, HttpMethod.PUT, governanceUri,
                json(without(governance, "authorityClass")), JSON, 400));
        rows.add(row("rule source governance: access status missing", putGovernance, HttpMethod.PUT, governanceUri,
                json(without(governance, "accessStatus")), JSON, 400));
        rows.add(row("rule source governance: unknown access status", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "accessStatus", "MAYBE")), JSON, 400));
        rows.add(row("rule source governance: no allowed host", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "allowedHosts", List.of())), JSON, 400));
        rows.add(row("rule source governance: allowed host with a space", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "allowedHosts", List.of("rules example.test"))), JSON, 400));
        rows.add(row("rule source governance: allowed host with a scheme", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "allowedHosts", List.of("https://rules.example.test"))), JSON, 400));
        rows.add(row("rule source governance: allowed path without a leading slash", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "allowedPathPrefixes", List.of("rules/"))), JSON, 400));
        rows.add(row("rule source governance: blank expected identifier", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "expectedIdentifiers", List.of(" "))), JSON, 400));
        rows.add(row("rule source governance: oversized access note", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "accessNote", "n".repeat(2001))), JSON, 400));
        rows.add(row("rule source governance: owner is not a UUID", putGovernance, HttpMethod.PUT, governanceUri,
                json(with(governance, "ownerUserId", "someone")), JSON, 400));
        rows.add(rawJson("rule source governance: body is not JSON", putGovernance, HttpMethod.PUT, governanceUri, "{not json", 400));
        rows.add(rawJson("rule source governance: empty object", putGovernance, HttpMethod.PUT, governanceUri, "{}", 400));

        // --- target states of a program (AC-2b) ---
        String postState = "POST /api/v1/programs/{id}/jurisdictions";
        rows.add(row("add target state: program id is not a UUID", postState, HttpMethod.POST, "/api/v1/programs/" + BAD_ID + "/jurisdictions",
                json(Map.of("jurisdiction", "UT")), JSON, 400));
        rows.add(row("add target state: unknown program", postState, HttpMethod.POST, "/api/v1/programs/" + ID + "/jurisdictions",
                json(Map.of("jurisdiction", "UT")), JSON, 404));
        rows.add(row("add target state: code missing", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions", "{}", JSON, 400));
        rows.add(row("add target state: code is not two capital letters", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions",
                json(Map.of("jurisdiction", "utah")), JSON, 400));
        rows.add(row("add target state: unknown code", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions",
                json(Map.of("jurisdiction", "ZZ")), JSON, 404));
        rows.add(row("add target state: control character in the code", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions",
                json(Map.of("jurisdiction", "U\u0000")), JSON, 400));
        rows.add(row("add target state: body is not JSON", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions", "{not json", JSON, 400));
        rows.add(signerRow("add target state: only an administrator", postState, HttpMethod.POST, "/api/v1/programs/" + PROGRAM + "/jurisdictions",
                json(Map.of("jurisdiction", "UT")), JSON, 403));
        // The tenant of this test is a demo one, so a file that is valid is refused with 409 (MODE-1) and every other fault is a 400.
        String postImport = "POST /api/v1/rule-sources/import";
        String importUri = ruleSources + "/import";
        Map<String, Object> importedSource = new LinkedHashMap<>();
        importedSource.put("jurisdictionCode", "UT");
        importedSource.put("licenseType", "CLINICAL_MENTAL_HEALTH_COUNSELING");
        importedSource.put("label", "Synthetic source");
        importedSource.put("url", "https://rules.example.test/synthetic");
        importedSource.put("checkIntervalHours", 168);
        importedSource.put("authorityClass", "STATUTE");
        importedSource.put("allowedHosts", List.of("rules.example.test"));
        importedSource.put("allowedPathPrefixes", List.of("/"));
        importedSource.put("expectedIdentifiers", List.of("58-60-405"));
        importedSource.put("accessStatus", "UNREVIEWED");
        importedSource.put("accessNote", "Located by search on 2026-11-28; not reviewed.");
        importedSource.put("provenance", "Synthetic.");
        Map<String, Object> importedFile = Map.of("registry", "synthetic", "sources", List.of(importedSource));
        rows.add(rawJson("rule sources import: body is not JSON", postImport, HttpMethod.POST, importUri, "{not json", 400));
        rows.add(rawJson("rule sources import: empty object", postImport, HttpMethod.POST, importUri, "{}", 400));
        rows.add(rawJson("rule sources import: no sources", postImport, HttpMethod.POST, importUri, "{\"registry\":\"synthetic\",\"sources\":[]}", 400));
        rows.add(rawJson("rule sources import: a source that is not an object", postImport, HttpMethod.POST, importUri,
                "{\"registry\":\"synthetic\",\"sources\":[7]}", 400));
        rows.add(rawJson("rule sources import: an empty source", postImport, HttpMethod.POST, importUri,
                "{\"registry\":\"synthetic\",\"sources\":[null]}", 400));
        rows.add(rawJson("rule sources import: unknown authority class", postImport, HttpMethod.POST, importUri,
                json(with(importedFile, "sources", List.of(with(importedSource, "authorityClass", "NEWSPAPER")))), 400));
        rows.add(rawJson("rule sources import: access is not UNREVIEWED", postImport, HttpMethod.POST, importUri,
                json(with(importedFile, "sources", List.of(with(importedSource, "accessStatus", "PERMITTED")))), 400));
        rows.add(rawJson("rule sources import: provenance missing", postImport, HttpMethod.POST, importUri,
                json(with(importedFile, "sources", List.of(without(importedSource, "provenance")))), 400));
        rows.add(rawJson("rule sources import: URL outside the allowed host", postImport, HttpMethod.POST, importUri,
                json(with(importedFile, "sources", List.of(with(importedSource, "allowedHosts", List.of("other.example.test"))))), 400));
        rows.add(rawJson("rule sources import: a valid file for a demo organisation", postImport, HttpMethod.POST, importUri, json(importedFile), 409));
        rows.add(new Row("rule sources import: a signer", postImport, HttpMethod.POST, importUri, json(importedFile), JSON, 403, As.SIGNER));
        rows.add(new Row("rule sources import: no session", postImport, HttpMethod.POST, importUri, json(importedFile), JSON, 401, As.ANONYMOUS));

        // --- academic sources (AC-2) ---
        Map<String, Object> academicFolder = Map.of("label", "Fictional registrar export", "kind", "DROP_FOLDER", "scheduleMinutes", 60,
                "dropPath", "northfield");
        Map<String, Object> academicSftp = Map.of("label", "Fictional SFTP export", "kind", "SFTP", "scheduleMinutes", 60,
                "host", "files.example.test", "user", "lexvay-export", "remoteDirectory", "/exports",
                "hostKeyFingerprint", "SHA256:NJQCSRhTKPjKLMnK0YsP82gv6H8fp2CmWi+laCpaZOs", "privateKeyEnv", "LEXVAY_ACADEMIC_KEY_FICTIONAL");
        String academic = "/api/v1/academic-sources";
        String postAcademic = "POST /api/v1/academic-sources";
        bodies.post("academic sources create: label missing", postAcademic, academic, without(academicFolder, "label"));
        bodies.post("academic sources create: oversized label", postAcademic, academic, with(academicFolder, "label", "l".repeat(151)));
        bodies.post("academic sources create: control character in label", postAcademic, academic, with(academicFolder, "label", "a\u0000b"));
        bodies.post("academic sources create: kind missing", postAcademic, academic, without(academicFolder, "kind"));
        bodies.post("academic sources create: unknown kind", postAcademic, academic, with(academicFolder, "kind", "FTP"));
        bodies.post("academic sources create: schedule below fifteen minutes", postAcademic, academic, with(academicFolder, "scheduleMinutes", 14));
        bodies.post("academic sources create: schedule above a week", postAcademic, academic, with(academicFolder, "scheduleMinutes", 10081));
        bodies.post("academic sources create: schedule is not a number", postAcademic, academic, with(academicFolder, "scheduleMinutes", "hourly"));
        bodies.post("academic sources create: drop path missing", postAcademic, academic, without(academicFolder, "dropPath"));
        bodies.post("academic sources create: drop path climbs out of the root", postAcademic, academic, with(academicFolder, "dropPath", "../outside"));
        bodies.post("academic sources create: drop path is absolute", postAcademic, academic, with(academicFolder, "dropPath", "/etc"));
        bodies.post("academic sources create: control character in drop path", postAcademic, academic, with(academicFolder, "dropPath", "a\u0000b"));
        bodies.post("academic sources create: oversized drop path", postAcademic, academic, with(academicFolder, "dropPath", "d".repeat(301)));
        bodies.post("academic sources create: scope entry is blank", postAcademic, academic, with(academicFolder, "programScope", List.of(" ")));
        bodies.post("academic sources create: scope is not a list", postAcademic, academic, with(academicFolder, "programScope", "P1"));
        bodies.post("academic sources create: SFTP settings on a drop folder", postAcademic, academic, with(academicFolder, "host", "files.example.test"));
        bodies.post("academic sources create: SFTP host missing", postAcademic, academic, without(academicSftp, "host"));
        bodies.post("academic sources create: SFTP host with a space", postAcademic, academic, with(academicSftp, "host", "files example"));
        bodies.post("academic sources create: SFTP port out of range", postAcademic, academic, with(academicSftp, "port", 70000));
        bodies.post("academic sources create: SFTP user with a slash", postAcademic, academic, with(academicSftp, "user", "a/b"));
        bodies.post("academic sources create: SFTP directory is relative", postAcademic, academic, with(academicSftp, "remoteDirectory", "exports"));
        bodies.post("academic sources create: SFTP directory climbs", postAcademic, academic, with(academicSftp, "remoteDirectory", "/exports/../etc"));
        bodies.post("academic sources create: host key fingerprint is not SHA-256", postAcademic, academic, with(academicSftp, "hostKeyFingerprint", "MD5:aa"));
        bodies.post("academic sources create: host key fingerprint missing", postAcademic, academic, without(academicSftp, "hostKeyFingerprint"));
        bodies.post("academic sources create: key variable of another name", postAcademic, academic, with(academicSftp, "privateKeyEnv", "PATH"));
        bodies.post("academic sources create: drop path on an SFTP source", postAcademic, academic, with(academicSftp, "dropPath", "northfield"));
        rows.add(rawJson("academic sources create: body is not JSON", postAcademic, HttpMethod.POST, academic, "{not json", 400));
        rows.add(signerRow("academic sources create: only an administrator", postAcademic, HttpMethod.POST, academic, json(academicFolder), JSON, 403));
        rows.add(row("academic sources list: hostile query parameter is ignored", "GET /api/v1/academic-sources", HttpMethod.GET,
                academic + "?q=%00%ff", null, null, 200));
        rows.add(anonymousRow("academic sources list: no session", "GET /api/v1/academic-sources", HttpMethod.GET, academic, 401));
        String putAcademic = "PUT /api/v1/academic-sources/{id}";
        Map<String, Object> academicRun = Map.of("active", true, "scheduleMinutes", 60);
        rows.add(row("academic source update: id is not a UUID", putAcademic, HttpMethod.PUT, academic + "/" + BAD_ID, json(academicRun), JSON, 400));
        rows.add(row("academic source update: unknown source", putAcademic, HttpMethod.PUT, academic + "/" + ID, json(academicRun), JSON, 404));
        rows.add(rawJson("academic source update: flag missing", putAcademic, HttpMethod.PUT, academic + "/" + ID, json(without(academicRun, "active")), 400));
        rows.add(rawJson("academic source update: schedule below fifteen minutes", putAcademic, HttpMethod.PUT, academic + "/" + ID,
                json(with(academicRun, "scheduleMinutes", 1)), 400));
        rows.add(rawJson("academic source update: body is not JSON", putAcademic, HttpMethod.PUT, academic + "/" + ID, "{not json", 400));
        rows.add(signerRow("academic source update: only an administrator", putAcademic, HttpMethod.PUT, academic + "/" + ID, json(academicRun), JSON, 403));
        String postSync = "POST /api/v1/academic-sources/{id}/sync";
        rows.add(row("academic source sync: id is not a UUID", postSync, HttpMethod.POST, academic + "/" + BAD_ID + "/sync", null, null, 400));
        rows.add(row("academic source sync: unknown source", postSync, HttpMethod.POST, academic + "/" + ID + "/sync", null, null, 404));
        rows.add(signerRow("academic source sync: only an administrator", postSync, HttpMethod.POST, academic + "/" + ID + "/sync", null, null, 403));
        String getSyncs = "GET /api/v1/academic-sources/{id}/syncs";
        rows.add(row("academic source syncs: id is not a UUID", getSyncs, HttpMethod.GET, academic + "/" + BAD_ID + "/syncs", null, null, 400));
        rows.add(row("academic source syncs: unknown source", getSyncs, HttpMethod.GET, academic + "/" + ID + "/syncs", null, null, 404));
        rows.add(row("academic source syncs: limit below minimum", getSyncs, HttpMethod.GET, academic + "/" + ID + "/syncs?limit=0", null, null, 400));
        rows.add(row("academic source syncs: limit above maximum", getSyncs, HttpMethod.GET, academic + "/" + ID + "/syncs?limit=201", null, null, 400));
        rows.add(row("academic source syncs: limit is not a number", getSyncs, HttpMethod.GET, academic + "/" + ID + "/syncs?limit=many", null, null, 400));

        // --- reports ---
        rows.add(row("report request: determination id is not a UUID", "POST /api/v1/determinations/{id}/report", HttpMethod.POST,
                "/api/v1/determinations/" + BAD_ID + "/report", null, null, 400));
        rows.add(row("report download: id is not a UUID", "GET /api/v1/reports/{id}", HttpMethod.GET, "/api/v1/reports/" + BAD_ID, null, null, 400));

        // --- evidence packages (F15) ---
        String requestPackage = "POST /api/v1/determinations/{id}/package";
        rows.add(row("package request: determination id is not a UUID", requestPackage, HttpMethod.POST,
                "/api/v1/determinations/" + BAD_ID + "/package", null, null, 400));
        rows.add(row("package request: unknown determination", requestPackage, HttpMethod.POST,
                "/api/v1/determinations/" + ID + "/package", null, null, 404));
        rows.add(anonymousRow("package request: no session", requestPackage, HttpMethod.POST, "/api/v1/determinations/" + ID + "/package", 401));
        rows.add(row("package status: id is not a UUID", "GET /api/v1/packages/{id}", HttpMethod.GET, "/api/v1/packages/" + BAD_ID, null, null, 400));
        rows.add(row("package status: unknown package", "GET /api/v1/packages/{id}", HttpMethod.GET, "/api/v1/packages/" + ID, null, null, 404));
        rows.add(row("package file: id is not a UUID", "GET /api/v1/packages/{id}/file", HttpMethod.GET,
                "/api/v1/packages/" + BAD_ID + "/file", null, null, 400));
        rows.add(row("package file: unknown package", "GET /api/v1/packages/{id}/file", HttpMethod.GET,
                "/api/v1/packages/" + ID + "/file", null, null, 404));
        return rows;
    }

    /** Bodies built from a valid base with one field spoiled; all are JSON POSTs expected to answer 400. */
    private record BodyRows(List<Row> rows) {
        void post(String name, String endpoint, String uri, Map<String, Object> body) {
            rows.add(rawJson(name, endpoint, HttpMethod.POST, uri, json(body), 400));
        }
    }

    private static Row row(String name, String endpoint, HttpMethod method, String uri, String body, String contentType, int status) {
        return new Row(name, endpoint, method, uri, body, contentType, status, As.ADMIN);
    }

    private static Row signerRow(String name, String endpoint, HttpMethod method, String uri, String body, String contentType, int status) {
        return new Row(name, endpoint, method, uri, body, contentType, status, As.SIGNER);
    }

    private static Row anonymousRow(String name, String endpoint, HttpMethod method, String uri, int status) {
        return new Row(name, endpoint, method, uri, null, null, status, As.ANONYMOUS);
    }

    private static Row anonymousJson(String name, String endpoint, String uri, String body) {
        return new Row(name, endpoint, HttpMethod.POST, uri, body, JSON, 400, As.ANONYMOUS);
    }

    private static Row rawJson(String name, String endpoint, HttpMethod method, String uri, String body, int status) {
        return row(name, endpoint, method, uri, body, JSON, status);
    }

    private static Map<String, Object> with(Map<String, Object> base, String key, Object value) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        copy.put(key, value);
        return copy;
    }

    private static Map<String, Object> without(Map<String, Object> base, String key) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        copy.remove(key);
        return copy;
    }

    private static String json(Object value) {
        return MAPPER.writeValueAsString(value);
    }
}
