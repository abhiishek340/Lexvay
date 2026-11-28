package com.lexvay.academic;

import com.lexvay.document.DocumentKind;
import com.lexvay.pathway.GroupKind;
import com.lexvay.program.CreditUnit;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Manifest version 1: the structure of a curriculum and the documents that describe it, by the institution's own ids
 * (docs/OPERATIONS.md, "Academic exports"). It has no student data, and a key that suggests it does is refused before the
 * schema is applied ({@link ManifestParser}). {@code FULL} lists everything the institution holds; {@code DELTA} lists
 * what changed. Only {@code deletedIds} withdraw anything.
 */
public record ExportManifest(int schemaVersion, String exportId, String sourceId, OffsetDateTime generatedAt, Mode mode,
                             List<Program> programs, List<Course> courses, List<Group> pathwayGroups, List<Document> documents,
                             List<String> deletedIds) {

    public enum Mode {
        FULL, DELTA
    }

    public record Program(String id, String name, String licenseType, String catalogYear) {
    }

    /** {@code credits} null means the export does not say; {@code creditUnit} defaults to SEMESTER. */
    public record Course(String id, String programId, String code, String title, String catalogYear, BigDecimal credits,
                         CreditUnit creditUnit, boolean required) {

        public Course {
            creditUnit = creditUnit == null ? CreditUnit.SEMESTER : creditUnit;
        }
    }

    /** One graduation group of a program and catalog year, by the ids of its courses. A minimum fits the kind of the group. */
    public record Group(String id, String programId, String catalogYear, String label, GroupKind kind, Integer minCount,
                        BigDecimal minCredits, List<String> courseIds) {
    }

    /** Exactly one of {@code courseId} and {@code programId} is set. {@code version} grows when the institution revises the file. */
    public record Document(String id, int version, String sha256, String relativePath, DocumentKind type, String courseId,
                           String programId) {
    }

    public ExportManifest {
        pathwayGroups = pathwayGroups == null ? List.of() : pathwayGroups;
    }
}
