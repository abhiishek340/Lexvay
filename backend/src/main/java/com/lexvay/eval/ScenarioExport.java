package com.lexvay.eval;

import com.lexvay.academic.AcademicSource;
import com.lexvay.academic.AcademicSourceKind;
import com.lexvay.academic.AcademicSourceService;
import com.lexvay.academic.AcademicSync;
import com.lexvay.academic.CreateAcademicSourceRequest;
import com.lexvay.common.TenantContext;
import com.lexvay.document.DocumentService;
import com.lexvay.job.JobRunner;
import com.lexvay.seed.SeedManifest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import tools.jackson.databind.ObjectMapper;

/**
 * The institution's side of a scenario (EV-3): a drop folder holding the academic export the lab writes, and the sync that
 * reads it through {@link AcademicSourceService} and the sync job, the path a real export takes. The first export brings the
 * seeded curriculum in as a program (courses, graduation groups and documents, with the seed's own PDFs); a later one
 * withdraws what a scenario names. Ids are the course code and the file name with a prefix, so a scenario can name them.
 * Closing the export removes the folder.
 */
final class ScenarioExport implements AutoCloseable {

    private static final String PROGRAM = "program";

    private final AcademicSourceService sources;
    private final JobRunner jobs;
    private final ObjectMapper json;
    private final Path folder;
    private final UUID sourceId;
    private final Instant start;
    private int exports;

    /** Registers the folder as a source of the current tenant; the caller is an administrator. */
    ScenarioExport(AcademicSourceService sources, JobRunner jobs, ObjectMapper json, Path dropRoot, Instant start) {
        this.sources = sources;
        this.jobs = jobs;
        this.json = json;
        this.start = start.truncatedTo(ChronoUnit.SECONDS);
        this.folder = dropRoot.resolve(TenantContext.require().toString()).resolve("lab-" + UUID.randomUUID());
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create " + folder, e);
        }
        AcademicSource source = sources.create(new CreateAcademicSourceRequest("Fictional registrar export (evaluation lab)",
                AcademicSourceKind.DROP_FOLDER, null, 60, folder.getFileName().toString(), null, null, null, null, null, null));
        this.sourceId = source.id();
    }

    static String courseId(String code) {
        return "C:" + code;
    }

    static String documentId(String file) {
        return "D:" + file;
    }

    /** The first export: the seed's program, courses, groups and documents under the given name and license type. */
    void bringIn(SeedManifest.Tenant seed, Path seedDir, String programName, String licenseType) {
        Map<String, Object> manifest = manifest("FULL");
        String catalogYear = seed.program().catalogYear();
        manifest.put("programs", List.of(Map.of("id", PROGRAM, "name", programName, "licenseType", licenseType, "catalogYear", catalogYear)));
        List<Map<String, Object>> courses = new ArrayList<>();
        List<Map<String, Object>> documents = new ArrayList<>();
        for (SeedManifest.Course c : seed.courses()) {
            Map<String, Object> course = new LinkedHashMap<>();
            course.put("id", courseId(c.code()));
            course.put("programId", PROGRAM);
            course.put("code", c.code());
            course.put("title", c.title());
            course.put("catalogYear", catalogYear);
            course.put("required", c.required());
            if (c.credits() != null) {
                course.put("credits", c.credits());
            }
            courses.add(course);
            if (c.syllabus() != null) {
                documents.add(document(seedDir, c.syllabus(), "SYLLABUS", "courseId", courseId(c.code())));
            }
        }
        for (SeedManifest.Document d : seed.documents()) {
            documents.add(document(seedDir, d.file(), d.kind(), "programId", PROGRAM));
        }
        manifest.put("courses", courses);
        manifest.put("pathwayGroups", groups(seed, catalogYear));
        manifest.put("documents", documents);
        write(manifest);
    }

    /**
     * A later export that gives each of these seed documents a second version: another file, whose text says only that the
     * course schedule changed, listed under the same id of the institution as the first (so the first stays beside it, rule 5).
     */
    void newVersion(SeedManifest.Tenant seed, List<String> files) {
        Map<String, Object> manifest = manifest("DELTA");
        List<Map<String, Object>> documents = new ArrayList<>();
        for (String file : files) {
            String relativePath = "docs/" + file.replace(".pdf", "") + "-v2.txt";
            byte[] bytes = ("SYNTHETIC FIXTURE: a later version of " + file + ". Only the meeting times of the course changed.\n")
                    .getBytes(StandardCharsets.UTF_8);
            put(relativePath, bytes);
            Map<String, Object> document = new LinkedHashMap<>();
            document.put("id", documentId(file));
            document.put("version", 2);
            document.put("sha256", DocumentService.sha256(bytes));
            document.put("relativePath", relativePath);
            document.put("type", "SYLLABUS");
            document.put("courseId", courseId(seed.courses().stream().filter(c -> file.equals(c.syllabus())).findFirst()
                    .orElseThrow(() -> new IllegalStateException("The seed holds no course with the syllabus " + file)).code()));
            documents.add(document);
        }
        manifest.put("documents", documents);
        write(manifest);
    }

    /** A later export that withdraws these ids and brings nothing in. */
    String withdraw(List<String> ids) {
        Map<String, Object> manifest = manifest("DELTA");
        manifest.put("deletedIds", ids);
        return write(manifest);
    }

    /** Asks for a sync, runs the queued jobs and returns the sync's report; a sync that did not complete is an error. */
    AcademicSync sync() {
        sources.syncNow(sourceId);
        jobs.runPending();
        AcademicSync sync = sources.syncs(sourceId, 1).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("The export was not read: no sync was recorded"));
        if (sync.status() != AcademicSync.Status.COMPLETED) {
            throw new IllegalStateException("The export was refused: " + sync.error());
        }
        return sync;
    }

    @Override
    public void close() {
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot remove " + folder, e);
        }
    }

    /** The groups the seeded program holds: every required course, then the seed's own groups, each as an export states them. */
    private static List<Map<String, Object>> groups(SeedManifest.Tenant seed, String catalogYear) {
        List<Map<String, Object>> groups = new ArrayList<>();
        groups.add(group("Required courses", "ALL_OF", null, null,
                seed.courses().stream().filter(SeedManifest.Course::required).map(c -> courseId(c.code())).toList(), catalogYear));
        for (SeedManifest.PathwayGroup g : seed.pathwayGroups()) {
            groups.add(group(g.label(), g.kind(), g.minCount(), g.minCredits(), g.courses().stream().map(ScenarioExport::courseId).toList(),
                    catalogYear));
        }
        return groups;
    }

    private static Map<String, Object> group(String label, String kind, Integer minCount, Object minCredits, List<String> courseIds,
                                             String catalogYear) {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("id", "G:" + label);
        group.put("programId", PROGRAM);
        group.put("catalogYear", catalogYear);
        group.put("label", label);
        group.put("kind", kind);
        if (minCount != null) {
            group.put("minCount", minCount);
        }
        if (minCredits != null) {
            group.put("minCredits", minCredits);
        }
        group.put("courseIds", courseIds);
        return group;
    }

    /** Copies the seed PDF into the folder and lists it; {@code ownerKey} is {@code courseId} or {@code programId}. */
    private Map<String, Object> document(Path seedDir, String file, String type, String ownerKey, String ownerId) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(seedDir.resolve("pdf").resolve(file));
        } catch (IOException e) {
            throw new UncheckedIOException("Missing seed PDF " + file + " (run make seed-pdfs)", e);
        }
        String relativePath = "docs/" + file;
        put(relativePath, bytes);
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", documentId(file));
        document.put("version", 1);
        document.put("sha256", DocumentService.sha256(bytes));
        document.put("relativePath", relativePath);
        document.put("type", type);
        document.put(ownerKey, ownerId);
        return document;
    }

    private Map<String, Object> manifest(String mode) {
        exports++;
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("schemaVersion", 1);
        manifest.put("exportId", "lab-export-" + exports);
        manifest.put("sourceId", sourceId.toString());
        manifest.put("generatedAt", start.plusSeconds(exports).toString());
        manifest.put("mode", mode);
        manifest.put("programs", List.of());
        manifest.put("courses", List.of());
        manifest.put("documents", List.of());
        manifest.put("deletedIds", List.of());
        return manifest;
    }

    /** Writes the manifest; the id of the export. */
    private String write(Map<String, Object> manifest) {
        put("manifest.json", json.writeValueAsBytes(manifest));
        return manifest.get("exportId").toString();
    }

    private void put(String relativePath, byte[] bytes) {
        try {
            Path file = folder.resolve(relativePath);
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + relativePath, e);
        }
    }
}
