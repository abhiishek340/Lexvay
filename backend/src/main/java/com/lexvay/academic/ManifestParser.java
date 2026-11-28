package com.lexvay.academic;

import com.lexvay.llm.JsonSchemaValidator;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns the bytes of {@code manifest.json} into an {@link ExportManifest}, or refuses them with the reason. Product rule 8
 * comes first: a key anywhere in the file that suggests data about students rejects the whole manifest, before the schema
 * (which has no such key either) is applied, so the reason says what the file must not hold.
 */
@Component
class ManifestParser {

    static final String SCHEMA = "schemas/academic-export-v1.json";
    /** The keys of product rule 8. Matched anywhere in a key, in any case. */
    static final Pattern STUDENT_DATA_KEY = Pattern.compile("student|grade|roster|enrol|ssn|dob|transcript", Pattern.CASE_INSENSITIVE);
    private static final int MAX_SCHEMA_ERRORS = 5;
    private static final int MAX_ERROR_CHARS = 300;

    private final ObjectMapper json;
    private final JsonSchemaValidator validator;

    ManifestParser(ObjectMapper json) {
        this.json = json;
        this.validator = new JsonSchemaValidator(json, SCHEMA);
    }

    ExportManifest parse(byte[] bytes) {
        JsonSchemaValidator.Result result = validator.validate(decode(bytes));
        if (result.value() == null) {
            throw new ExportRejected("The manifest is not valid: " + result.errors().get(0));
        }
        rejectStudentData(result.value(), "");
        if (!result.valid()) {
            List<String> shown = result.errors().stream().limit(MAX_SCHEMA_ERRORS).map(ManifestParser::shortened).toList();
            throw new ExportRejected("The manifest does not follow schema 1: " + String.join("; ", shown)
                    + (result.errors().size() > MAX_SCHEMA_ERRORS ? "; and " + (result.errors().size() - MAX_SCHEMA_ERRORS) + " more" : ""));
        }
        ExportManifest manifest = json.treeToValue(result.value(), ExportManifest.class);
        requireDistinctIds(manifest);
        return manifest;
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new ExportRejected("The manifest is not UTF-8 text");
        }
    }

    private static void rejectStudentData(JsonNode node, String path) {
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> property : node.properties()) {
                String where = path + "/" + property.getKey();
                if (STUDENT_DATA_KEY.matcher(property.getKey()).find()) {
                    throw new ExportRejected("The manifest has the key " + ExportPaths.printable(where)
                            + ", which suggests data about students; an export may hold none, so the whole manifest is refused");
                }
                rejectStudentData(property.getValue(), where);
            }
        } else if (node.isArray()) {
            int index = 0;
            for (JsonNode element : node) {
                rejectStudentData(element, path + "/" + index++);
            }
        }
    }

    /** One id names one thing: no id is used for two items of the export, and none is both listed and withdrawn. */
    private static void requireDistinctIds(ExportManifest manifest) {
        Set<String> seen = new HashSet<>();
        manifest.programs().forEach(p -> requireNew(seen, p.id()));
        manifest.courses().forEach(c -> requireNew(seen, c.id()));
        manifest.pathwayGroups().forEach(g -> requireNew(seen, g.id()));
        manifest.documents().forEach(d -> requireNew(seen, d.id()));
        for (String deleted : manifest.deletedIds()) {
            if (seen.contains(deleted)) {
                throw new ExportRejected("The id " + ExportPaths.printable(deleted) + " is both listed and withdrawn in this export");
            }
        }
    }

    private static void requireNew(Set<String> seen, String id) {
        if (!seen.add(id)) {
            throw new ExportRejected("The id " + ExportPaths.printable(id) + " is used for more than one item of the export");
        }
    }

    private static String shortened(String message) {
        return message.length() <= MAX_ERROR_CHARS ? message : message.substring(0, MAX_ERROR_CHARS) + "...";
    }
}
