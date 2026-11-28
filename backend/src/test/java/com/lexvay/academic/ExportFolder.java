package com.lexvay.academic;

import com.lexvay.document.DocumentService;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;

/**
 * An export as an institution leaves it: {@code manifest.json} and the files it lists, in a directory. The content is
 * fictional, like every fixture of this repository. Each method changes the manifest in memory; {@link #write()} puts it
 * on disk, so a test can write an export, run a sync, change the export and run another.
 */
final class ExportFolder {

    private final Path directory;
    private final ObjectMapper json;
    private final Map<String, Object> manifest = new LinkedHashMap<>();

    ExportFolder(Path directory, ObjectMapper json, UUID sourceId) {
        this.directory = directory;
        this.json = json;
        manifest.put("schemaVersion", 1);
        manifest.put("exportId", "export-1");
        manifest.put("sourceId", sourceId.toString());
        manifest.put("generatedAt", "2026-11-28T02:00:00Z");
        manifest.put("mode", "FULL");
        clear();
    }

    /** Takes every program, course, group, document and withdrawal out of the manifest, for the next export to start from nothing. */
    ExportFolder clear() {
        manifest.put("programs", new ArrayList<Map<String, Object>>());
        manifest.put("courses", new ArrayList<Map<String, Object>>());
        manifest.put("documents", new ArrayList<Map<String, Object>>());
        manifest.put("deletedIds", new ArrayList<String>());
        manifest.remove("pathwayGroups");
        return this;
    }

    Path directory() {
        return directory;
    }

    ExportFolder set(String key, Object value) {
        manifest.put(key, value);
        return this;
    }

    ExportFolder exportId(String exportId) {
        return set("exportId", exportId);
    }

    ExportFolder generatedAt(String generatedAt) {
        return set("generatedAt", generatedAt);
    }

    ExportFolder mode(String mode) {
        return set("mode", mode);
    }

    @SuppressWarnings("unchecked")
    private <T> List<T> list(String key) {
        return (List<T>) manifest.computeIfAbsent(key, k -> new ArrayList<T>());
    }

    ExportFolder program(String id, String name) {
        return program(id, name, "Fictional counselor license");
    }

    ExportFolder program(String id, String name, String licenseType) {
        list("programs").add(new LinkedHashMap<>(Map.of("id", id, "name", name, "licenseType", licenseType, "catalogYear", "2026-27")));
        return this;
    }

    ExportFolder course(String id, String programId, String code, String catalogYear, String credits, boolean required) {
        Map<String, Object> course = new LinkedHashMap<>(Map.of("id", id, "programId", programId, "code", code,
                "title", "Fictional " + code, "catalogYear", catalogYear, "required", required));
        if (credits != null) {
            course.put("credits", new BigDecimal(credits));
        }
        list("courses").add(course);
        return this;
    }

    ExportFolder group(String id, String programId, String catalogYear, String label, String kind, Integer minCount, String... courseIds) {
        Map<String, Object> group = new LinkedHashMap<>(Map.of("id", id, "programId", programId, "catalogYear", catalogYear,
                "label", label, "kind", kind, "courseIds", List.of(courseIds)));
        if (minCount != null) {
            group.put("minCount", minCount);
        }
        list("pathwayGroups").add(group);
        return this;
    }

    /** Writes the file and lists it for a course ({@code owner} "course") or a program ({@code owner} "program"). */
    ExportFolder document(String id, int version, String relativePath, String type, String owner, String ownerId, String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        file(relativePath, bytes);
        list("documents").add(entry(id, version, relativePath, type, owner, ownerId, DocumentService.sha256(bytes)));
        return this;
    }

    /** A document entry whose hash the caller chose, for a file that is not what the manifest says. */
    static Map<String, Object> entry(String id, int version, String relativePath, String type, String owner, String ownerId, String sha256) {
        return new LinkedHashMap<>(Map.of("id", id, "version", version, "sha256", sha256, "relativePath", relativePath,
                "type", type, owner + "Id", ownerId));
    }

    ExportFolder listDocument(Map<String, Object> entry) {
        list("documents").add(entry);
        return this;
    }

    ExportFolder deleted(String id) {
        list("deletedIds").add(id);
        return this;
    }

    /** Removes a program, a course or a document from the manifest again, as an export that no longer lists it. */
    ExportFolder drop(String key, String id) {
        list(key).removeIf(item -> item instanceof Map<?, ?> map && id.equals(map.get("id")));
        return this;
    }

    void file(String relativePath, byte[] bytes) {
        try {
            Path path = directory.resolve(relativePath);
            Files.createDirectories(path.getParent());
            Files.write(path, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    void write() {
        file("manifest.json", json.writeValueAsBytes(manifest));
    }
}
