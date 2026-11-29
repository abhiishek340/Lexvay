package com.lexvay.catalog;

import com.lexvay.privacy.DocumentPrivacy;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** What the stored documents and the accepted proposals of a program say, as the evidence manifest needs it: one statement. */
@Repository
class ManifestRepository {

    /**
     * {@code yearNamed}: some page of some document of the program contains the catalog year (the whole text, ignoring case).
     * {@code supervisionMentioned}: some page of a handbook contains "supervis". {@code coursesWithSyllabus}: courses that a
     * syllabus of the program belongs to. {@code describedCodes}: course codes, without spaces and in capitals, whose
     * description a person accepted.
     */
    record Stored(boolean yearNamed, boolean supervisionMentioned, Set<UUID> coursesWithSyllabus, Set<String> describedCodes) {
    }

    private final JdbcClient jdbc;

    ManifestRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** What a held document says (PRIV-1) is not evidence of anything: the text checks and the syllabus check leave such documents out. */
    Stored read(UUID programId, String catalogYear) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM document d JOIN document_page pg ON pg.document_id = d.id
                               WHERE d.program_id = :program AND %1$s AND strpos(lower(pg.text), lower(:catalogYear)) > 0) AS year_named,
                       EXISTS (SELECT 1 FROM document d JOIN document_page pg ON pg.document_id = d.id
                               WHERE d.program_id = :program AND %1$s AND d.kind = 'HANDBOOK' AND pg.text ILIKE '%%supervis%%') AS supervision_mentioned,
                       coalesce((SELECT array_agg(DISTINCT cv.course_id) FROM document d JOIN course_version cv ON cv.id = d.course_version_id
                                 WHERE d.program_id = :program AND %1$s AND d.kind = 'SYLLABUS'), '{}') AS courses_with_syllabus,
                       coalesce((SELECT array_agg(DISTINCT upper(regexp_replace(p.payload ->> 'code', '\\s+', '', 'g')))
                                 FROM academic_proposal p JOIN academic_proposal_decision x ON x.proposal_id = p.id
                                 WHERE p.program_id = :program AND p.kind = 'COURSE_DESCRIPTION' AND x.decision = 'ACCEPTED'), '{}') AS described_codes
                """.formatted(DocumentPrivacy.released("d"))).param("program", programId).param("catalogYear", catalogYear)
                .query((rs, i) -> new Stored(rs.getBoolean("year_named"), rs.getBoolean("supervision_mentioned"),
                        Set.of((UUID[]) rs.getArray("courses_with_syllabus").getArray()),
                        Set.of((String[]) rs.getArray("described_codes").getArray())))
                .single();
    }
}
