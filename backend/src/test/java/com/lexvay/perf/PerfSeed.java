package com.lexvay.perf;

import com.lexvay.seed.ModelStrategy;
import com.lexvay.seed.SeedLoader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

/**
 * Fills the database with more tenants than the demo has: the fictional seed loaded again and again under
 * other tenant names and e-mail addresses, so planner statistics and row-level security see realistic volume.
 */
final class PerfSeed {

    private PerfSeed() {
    }

    /** Loads {@code copies} renamed copies of the seed through the real services (about a second each). */
    static void loadCopies(SeedLoader loader, Path seedDir, String password, ModelStrategy model, int copies) {
        Path work = createTempDir();
        try {
            String manifest = Files.readString(seedDir.resolve("manifest.yml"), StandardCharsets.UTF_8);
            for (String shared : List.of("pdf", "rules", "fake-llm.yml")) {
                Files.createSymbolicLink(work.resolve(shared), seedDir.toAbsolutePath().resolve(shared));
            }
            IntStream.rangeClosed(1, copies).forEach(n -> {
                String renamed = manifest
                        .replace("name: Northfield University", "name: Northfield University " + n)
                        .replace("name: Westbrook College", "name: Westbrook College " + n)
                        .replace("@northfield.example", "." + n + "@northfield.example")
                        .replace("@westbrook.example", "." + n + "@westbrook.example");
                try {
                    Files.writeString(work.resolve("manifest.yml"), renamed, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                loader.load(work, password, model);
            });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Rows the seed never produces but a tenant that has used the product for a while has: repeated
     * assessments per program, signed or reopened determinations with their evidence reports (generated after V018
     * with a content hash, generated before it without one, or still queued), and a review history on most mappings
     * (none, an open evidence request, a reopening, or a request answered and accepted), and the finished jobs
     * that pile up because jobs are never deleted (re-ingests, extractions, source checks), and the many sources
     * that are not due yet beside the few that are. Inserted as the
     * database owner of the test container (which bypasses row-level security) so that those tables are big
     * enough for the planner to consider an index. Synthetic; used only to check which indexes the planner chooses.
     */
    static void addHistoryVolume(Statement admin) throws SQLException {
        admin.execute("""
                INSERT INTO assessment (tenant_id, program_id, status, started_at, finished_at, llm_model, prompt_version)
                SELECT p.tenant_id, p.id, CASE WHEN g % 5 = 0 THEN 'FAILED' ELSE 'FINISHED' END,
                       now() - g * interval '1 day', now() - g * interval '1 day', 'fake', 'match-v1'
                FROM program p CROSS JOIN generate_series(1, 20) g
                """);
        admin.execute("""
                INSERT INTO determination (tenant_id, program_id, jurisdiction_id, rule_version_id, assessment_id, outcome,
                                           signed_by, status, versions_hash)
                SELECT a.tenant_id, a.program_id, rv.jurisdiction_id, rv.id, a.id, 'MEETS', u.id,
                       CASE WHEN g % 4 = 0 THEN 'REOPENED' ELSE 'SIGNED' END, repeat('ab', 32)
                FROM assessment a
                JOIN rule_version rv ON rv.tenant_id = a.tenant_id
                CROSS JOIN generate_series(1, 2) g
                JOIN LATERAL (SELECT id FROM app_user WHERE tenant_id = a.tenant_id LIMIT 1) u ON true
                """);
        admin.execute("""
                INSERT INTO report (tenant_id, determination_id, storage_key, status, content_sha256, created_at)
                SELECT d.tenant_id, d.id, CASE WHEN g < 3 THEN d.tenant_id || '/report-synthetic-' || d.id || '-' || g END,
                       CASE WHEN g < 3 THEN 'READY' ELSE 'QUEUED' END,
                       CASE WHEN g = 1 THEN encode(sha256(convert_to(d.id || '-' || g, 'UTF8')), 'hex') END,
                       now() - g * interval '1 hour'
                FROM determination d CROSS JOIN generate_series(1, 3) g
                """);
        admin.execute("""
                INSERT INTO job (tenant_id, type, entity_id, payload, status, created_at)
                SELECT d.tenant_id, 'INGEST_DOCUMENT', d.id, jsonb_build_object('documentId', d.id), 'DONE', now() - g * interval '1 hour'
                FROM document d CROSS JOIN generate_series(1, 20) g
                UNION ALL
                SELECT rv.tenant_id, 'EXTRACT_REQUIREMENTS', rv.id, jsonb_build_object('ruleVersionId', rv.id), 'DONE', now() - g * interval '1 hour'
                FROM rule_version rv CROSS JOIN generate_series(1, 20) g
                UNION ALL
                SELECT rs.tenant_id, 'CHECK_RULE_SOURCE', rs.id, jsonb_build_object('ruleSourceId', rs.id), 'DONE', now() - g * interval '1 day'
                FROM rule_source rs CROSS JOIN generate_series(1, 30) g
                """);
        // After the job volume above, which is one row per source and day: these sources have no history of their own.
        admin.execute("""
                INSERT INTO rule_source (tenant_id, jurisdiction_id, license_type, label, url, check_interval_hours, next_check_at,
                                         allowed_hosts, access_status)
                SELECT rs.tenant_id, rs.jurisdiction_id, rs.license_type, 'Synthetic source ' || g,
                       'https://example.invalid/rules/' || g, 24, now() + g * interval '1 hour',
                       ARRAY['example.invalid'], 'PERMITTED'
                FROM rule_source rs CROSS JOIN generate_series(1, 200) g
                """);
        admin.execute("""
                INSERT INTO review_event (tenant_id, mapping_id, kind, note, user_id, created_at)
                SELECT m.tenant_id, m.id, k.kind, 'Synthetic history.', u.id, now() - (4 - k.n) * interval '1 hour'
                FROM mapping m
                JOIN LATERAL (SELECT id FROM app_user WHERE tenant_id = m.tenant_id LIMIT 1) u ON true
                CROSS JOIN (VALUES (1, 'EVIDENCE_REQUESTED'), (2, 'REOPENED'), (3, 'ACCEPTED')) k(n, kind)
                WHERE k.n <= CASE WHEN abs(hashtext(m.id::text)) % 10 < 3 THEN 0
                                  WHEN abs(hashtext(m.id::text)) % 10 < 6 THEN 3
                                  WHEN abs(hashtext(m.id::text)) % 10 < 8 THEN 1 ELSE 2 END
                """);
    }

    /**
     * Academic sources, their sync reports, withdrawals and origins, for every tenant that has none: five sources of which one is due, and sixty
     * reports each (a source that syncs daily for two months), so the due query and the newest-reports list are planned
     * on tables the planner may index. Synthetic; inserted as the database superuser, which bypasses row-level security.
     */
    static void addAcademicExports(Statement admin) throws SQLException {
        admin.execute("""
                INSERT INTO academic_source (tenant_id, label, kind, drop_path, schedule_minutes, next_sync_at)
                SELECT t.id, 'Synthetic export ' || g, 'DROP_FOLDER', 'synthetic-' || g, 1440, now() + (g - 1) * interval '1 hour'
                FROM tenant t CROSS JOIN generate_series(1, 5) g
                WHERE NOT EXISTS (SELECT 1 FROM academic_source s WHERE s.tenant_id = t.id)
                """);
        admin.execute("""
                INSERT INTO academic_sync (tenant_id, source_id, job_id, status, export_id, mode, generated_at, started_at, finished_at, report)
                SELECT s.tenant_id, s.id, gen_random_uuid(), 'COMPLETED', 'export-' || g, 'DELTA', now() - g * interval '1 day',
                       now() - g * interval '1 day', now() - g * interval '1 day',
                       jsonb_build_object('counts', jsonb_build_object('programsCreated', 0, 'coursesCreated', 3, 'documentsStored', 2),
                                          'notInLastFull', '[]'::jsonb, 'withdrawn', '[]'::jsonb, 'warnings', '[]'::jsonb)
                FROM academic_source s CROSS JOIN generate_series(1, 60) g
                WHERE NOT EXISTS (SELECT 1 FROM academic_sync x WHERE x.source_id = s.id)
                """);
        // What an export withdrew: a third of the courses and documents of every tenant, so that the lookups of the views, the
        // pathway and the passage search (AC-2b) run on a table the planner may index.
        admin.execute("""
                INSERT INTO academic_tombstone (tenant_id, source_id, kind, external_id, entity_id, export_id)
                SELECT s.tenant_id, s.id, w.kind, w.kind || '-' || w.id, w.id, 'export-synthetic'
                FROM (SELECT tenant_id, id, 'COURSE' AS kind FROM course UNION ALL SELECT tenant_id, id, 'DOCUMENT' FROM document) w
                JOIN LATERAL (SELECT x.id, x.tenant_id FROM academic_source x WHERE x.tenant_id = w.tenant_id ORDER BY x.id LIMIT 1) s ON true
                WHERE abs(hashtext(w.id::text)) % 3 = 0
                  AND NOT EXISTS (SELECT 1 FROM academic_tombstone t WHERE t.entity_id = w.id)
                """);
        // Which export created a record (AC-2c): every program, course and document of every tenant was created by the first
        // source's newest sync, so that the origin lookups of the views run on a table the planner may index.
        admin.execute("""
                INSERT INTO external_ref (tenant_id, source_id, academic_sync_id, kind, external_id, external_version, entity_id)
                SELECT s.tenant_id, s.id, y.id, w.kind, w.kind || '-' || w.id, CASE WHEN w.kind = 'DOCUMENT' THEN 1 END, w.id
                FROM (SELECT tenant_id, id, 'PROGRAM' AS kind FROM program UNION ALL SELECT tenant_id, id, 'COURSE' FROM course
                      UNION ALL SELECT tenant_id, id, 'DOCUMENT' FROM document) w
                JOIN LATERAL (SELECT x.id, x.tenant_id FROM academic_source x WHERE x.tenant_id = w.tenant_id ORDER BY x.id LIMIT 1) s ON true
                JOIN LATERAL (SELECT z.id FROM academic_sync z WHERE z.source_id = s.id ORDER BY z.finished_at DESC LIMIT 1) y ON true
                WHERE NOT EXISTS (SELECT 1 FROM external_ref r WHERE r.entity_id = w.id)
                """);
    }

    /**
     * {@code rows} more withdrawals of documents for {@code tenantId}, the tenant the planner checks run as: an institution that
     * has exported for years has withdrawn thousands of records. The seeded third of a tenant's records is a handful of rows, so
     * few that an index on {@code tenant_id} alone reads about as little as the unique key (source, kind, external id) the
     * withdrawal lookup is built for (AC-2d), and which of the two the planner prefers then follows the physical order the
     * rows happened to be inserted in (D-840). At this volume a lookup by tenant reads thousands of rows and the unique key
     * wins whatever that order is; the table is then clustered by tenant, the order that favours the tenant index most, so the
     * test checks that worst case on every run instead of whichever order the seed insert happened to produce. Synthetic; the
     * records they name do not exist; inserted as the database superuser.
     */
    static void addWithdrawalVolume(Statement admin, UUID tenantId, int rows) throws SQLException {
        admin.execute("""
                INSERT INTO academic_tombstone (tenant_id, source_id, kind, external_id, entity_id, export_id)
                SELECT s.tenant_id, s.id, 'DOCUMENT', 'DOCUMENT-' || g.entity_id, g.entity_id, 'export-synthetic'
                FROM (SELECT gen_random_uuid() AS entity_id FROM generate_series(1, %d)) g
                JOIN LATERAL (SELECT x.id, x.tenant_id FROM academic_source x WHERE x.tenant_id = '%s' ORDER BY x.id LIMIT 1) s ON true
                """.formatted(rows, tenantId));
        admin.execute("CLUSTER academic_tombstone USING academic_tombstone_tenant_idx");
    }

    /**
     * Twenty proposals of a catalog reading for every document that belongs to a program, so that the list of a program's
     * proposals is planned on a table the planner may index. Synthetic; inserted as the database superuser, which bypasses
     * row-level security.
     */
    static void addCatalogProposals(Statement admin) throws SQLException {
        admin.execute("""
                INSERT INTO academic_proposal (tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, char_end, parser_version)
                SELECT d.tenant_id, d.program_id, d.id, 1, 'REQUIRED_COURSE',
                       jsonb_build_object('code', 'COUN ' || g, 'title', 'Synthetic course', 'credits', jsonb_build_object('min', 3, 'max', 3)),
                       'COUN ' || g || ' Synthetic course 3', g * 10, g * 10 + 8, 'perf-1'
                FROM document d
                JOIN document_page p ON p.document_id = d.id AND p.page_number = 1
                CROSS JOIN generate_series(1, 20) g
                WHERE d.program_id IS NOT NULL
                """);
    }

    /**
     * Audit entries as a log that has been used for months holds them: {@code perTenant} for every tenant, spread over
     * 180 days with five actions, inserted oldest first as a log grows, and {@code extra} more for {@code tenantId}, the tenant the planner
     * checks run as. The entries are append-only in the product (a trigger refuses updates and deletes) but may be
     * inserted; the owner connection bypasses row-level security. Synthetic; used to check how the audit list and
     * export are planned.
     */
    static void addAuditVolume(Statement admin, UUID tenantId, int perTenant, int extra) throws SQLException {
        admin.execute("""
                INSERT INTO audit_log (tenant_id, user_id, action, entity_type, entity_id, detail, created_at)
                SELECT tenant_id, user_id, action, 'mapping', gen_random_uuid(), jsonb_build_object('n', g), created_at
                FROM (
                    SELECT t.id AS tenant_id, u.id AS user_id, g,
                           (ARRAY['MAPPING_REVIEWED', 'ASSESSMENT_STARTED', 'DETERMINATION_SIGNED', 'LOGIN_SUCCEEDED',
                                  'DOCUMENT_UPLOADED'])[1 + g %% 5] AS action,
                           now() - random() * interval '180 days' AS created_at
                    FROM tenant t
                    JOIN LATERAL (SELECT id FROM app_user WHERE tenant_id = t.id LIMIT 1) u ON true
                    CROSS JOIN generate_series(1, %1$d) g
                    UNION ALL
                    SELECT t.id, u.id, g,
                           (ARRAY['MAPPING_REVIEWED', 'ASSESSMENT_STARTED', 'DETERMINATION_SIGNED', 'LOGIN_SUCCEEDED',
                                  'DOCUMENT_UPLOADED'])[1 + g %% 5],
                           now() - random() * interval '180 days'
                    FROM tenant t
                    JOIN LATERAL (SELECT id FROM app_user WHERE tenant_id = t.id LIMIT 1) u ON true
                    CROSS JOIN generate_series(1, %2$d) g
                    WHERE t.id = '%3$s'
                ) volume
                ORDER BY created_at
                """.formatted(perTenant, extra, tenantId));
    }

    /**
     * Queues every audit entry that is neither queued nor sealed for the sealer, which is what the application's own
     * write path does as it writes an entry; {@link #addAuditVolume} inserts as the owner and so bypasses it.
     */
    static void queueAuditVolume(Statement admin) throws SQLException {
        admin.execute("""
                INSERT INTO audit_unsealed (audit_id, tenant_id, created_at)
                SELECT a.id, a.tenant_id, a.created_at FROM audit_log a
                WHERE NOT EXISTS (SELECT 1 FROM audit_unsealed u WHERE u.audit_id = a.id)
                  AND NOT EXISTS (SELECT 1 FROM audit_seal s WHERE s.audit_id = a.id)
                """);
    }

    /** Two large finished assessments of one program, see {@link #addLargeAssessments}. */
    record LargeAssessments(UUID beforeRerun, UUID afterRerun) {
    }

    /**
     * What a program that re-ran an assessment on a superseded rule version holds, at a size well above the demo:
     * rule version {@code v1} with 500 requirements and its successor {@code v2} with 500 more, and, for the first
     * program of {@code tenantId}, an assessment with 500 mappings on {@code v1} before the re-run (every mapping is
     * current, though a successor exists) and one with 500 mappings on {@code v1} and 500 on {@code v2} after it
     * (the first 500 are hidden by D-066). Inserted as the database owner, like {@link #addHistoryVolume}.
     */
    static LargeAssessments addLargeAssessments(Statement admin, UUID tenantId) throws SQLException {
        UUID v1 = UUID.randomUUID();
        UUID v2 = UUID.randomUUID();
        UUID beforeRerun = UUID.randomUUID();
        UUID afterRerun = UUID.randomUUID();
        UUID program;
        UUID jurisdiction;
        UUID span;
        try (ResultSet row = admin.executeQuery("""
                SELECT (SELECT id FROM program WHERE tenant_id = '%1$s' ORDER BY created_at LIMIT 1),
                       (SELECT jurisdiction_id FROM rule_version WHERE tenant_id = '%1$s' ORDER BY created_at LIMIT 1),
                       (SELECT id FROM evidence_span WHERE tenant_id = '%1$s' ORDER BY created_at LIMIT 1)
                """.formatted(tenantId))) {
            row.next();
            program = row.getObject(1, UUID.class);
            jurisdiction = row.getObject(2, UUID.class);
            span = row.getObject(3, UUID.class);
        }
        admin.execute("""
                INSERT INTO rule_version (id, tenant_id, jurisdiction_id, license_type, label, source_url, legal_status,
                                          effective_from, dates_basis, supersedes_id, document_id)
                SELECT v.id, rv.tenant_id, rv.jurisdiction_id, rv.license_type, v.label, rv.source_url, rv.legal_status,
                       rv.effective_from, rv.dates_basis, v.supersedes_id, rv.document_id
                FROM (SELECT * FROM rule_version WHERE tenant_id = '%1$s' ORDER BY created_at LIMIT 1) rv
                CROSS JOIN (VALUES ('%2$s'::uuid, 'Perf rule set v1', NULL::uuid), ('%3$s'::uuid, 'Perf rule set v2', '%2$s'::uuid))
                       v(id, label, supersedes_id)
                ORDER BY v.label
                """.formatted(tenantId, v1, v2));
        admin.execute("""
                INSERT INTO requirement (tenant_id, rule_version_id, ref, title, text, type, ordinal)
                SELECT '%1$s', v.id, 'PERF-' || g, 'Perf requirement ' || g, 'Coursework in perf topic ' || g, 'SUBJECT', g
                FROM (VALUES ('%2$s'::uuid), ('%3$s'::uuid)) v(id) CROSS JOIN generate_series(1, 500) g
                """.formatted(tenantId, v1, v2));
        admin.execute("""
                INSERT INTO assessment (id, tenant_id, program_id, status, started_at, finished_at, llm_model, prompt_version)
                VALUES ('%2$s', '%1$s', '%4$s', 'FINISHED', now(), now(), 'fake', 'match-v1'),
                       ('%3$s', '%1$s', '%4$s', 'FINISHED', now(), now(), 'fake', 'match-v1')
                """.formatted(tenantId, beforeRerun, afterRerun, program));
        admin.execute("""
                INSERT INTO mapping (tenant_id, assessment_id, requirement_id, jurisdiction_id, finding, method, rationale, evidence_span_id)
                SELECT '%1$s', a.id, r.id, '%2$s', CASE WHEN r.ordinal %% 5 < 3 THEN 'EVIDENCE_FOUND' ELSE 'EVIDENCE_MISSING' END,
                       'MATCH', 'Synthetic mapping.', CASE WHEN r.ordinal %% 5 < 3 THEN '%3$s'::uuid END
                FROM requirement r
                JOIN (VALUES ('%4$s'::uuid, '%5$s'::uuid), ('%6$s'::uuid, '%5$s'::uuid), ('%6$s'::uuid, '%7$s'::uuid)) a(id, rule_version_id)
                  ON r.rule_version_id = a.rule_version_id
                """.formatted(tenantId, jurisdiction, span, beforeRerun, v1, afterRerun, v2));
        return new LargeAssessments(beforeRerun, afterRerun);
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("lexvay-perf-seed-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
