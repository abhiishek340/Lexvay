package com.lexvay.determination;

import com.lexvay.pathway.GroupKind;
import com.lexvay.report.ReportRepository;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DeterminationRepository {

    /**
     * One row per determination, with its newest ready report folded in by a lateral join (D-515): a program's list is
     * still one statement, never a query per determination.
     */
    private static final String SELECT = """
            SELECT d.id, d.program_id, j.code AS jurisdiction, d.jurisdiction_id, d.rule_version_id, rv.label AS rule_version_label,
                   d.assessment_id, d.outcome, d.signed_by, u.display_name AS signed_by_name, d.signed_at, d.status, d.versions_hash,
                   ARRAY(SELECT dcv.course_version_id FROM determination_course_version dcv
                         WHERE dcv.determination_id = d.id ORDER BY dcv.course_version_id) AS course_version_ids,
                   ARRAY(SELECT dpg.pathway_group_id FROM determination_pathway_group dpg
                         WHERE dpg.determination_id = d.id ORDER BY dpg.pathway_group_id) AS pathway_group_ids,
                   lr.id AS latest_ready_report_id, lr.created_at AS latest_ready_report_at
            FROM determination d
            JOIN jurisdiction j ON j.id = d.jurisdiction_id
            JOIN rule_version rv ON rv.id = d.rule_version_id
            JOIN app_user u ON u.id = d.signed_by
            """ + "LEFT JOIN LATERAL (" + ReportRepository.latestReady("d.id", "id, created_at") + ") lr ON true\n";

    /**
     * A SIGNED determination exists for an assessment and a jurisdiction (D-361). The single definition behind
     * {@link #hasSigned}, the evidence request view and the work queue; the arguments are SQL expressions: the
     * columns of the row it is tested for, or bind parameters.
     */
    public static String signedFor(String assessmentId, String jurisdictionId) {
        return "EXISTS (SELECT 1 FROM determination sd WHERE sd.assessment_id = " + assessmentId
                + " AND sd.jurisdiction_id = " + jurisdictionId + " AND sd.status = 'SIGNED')";
    }

    /**
     * When the determination {@code determinationId} (an SQL expression) was reopened: the time of its
     * DETERMINATION_REOPENED audit entry, because the determination row keeps no reopening time. Null for one never
     * reopened. Served by {@code audit_log_entity_idx}.
     */
    public static String reopenedAt(String determinationId) {
        return "(SELECT max(a.created_at) FROM audit_log a WHERE a.entity_id = " + determinationId
                + " AND a.action = 'DETERMINATION_REOPENED')";
    }

    /**
     * The RULE_STATUS change event that reopened the determination {@code determinationId} (an SQL expression), if one did, as a
     * subquery of the columns {@code rule_status} and {@code rule_status_on}, to be used as {@code LEFT JOIN LATERAL ... ON true}.
     * The event is found through the determination's DETERMINATION_REOPENED audit entry, which names it (a determination is reopened
     * once); the entry is served by {@code audit_log_entity_idx} and the event by its primary key.
     */
    public static String reopenedByRuleStatus(String determinationId) {
        return "(SELECT ce.rule_status, ce.rule_status_on FROM audit_log a "
                + "JOIN change_event ce ON ce.id = CAST(a.detail ->> 'changeEventId' AS uuid) "
                + "WHERE a.entity_id = " + determinationId + " AND a.action = 'DETERMINATION_REOPENED' AND ce.kind = 'RULE_STATUS' LIMIT 1)";
    }

    /** Why the determination was reopened, when the law it cites stopped being in force; empty for any other state or reason. */
    public java.util.Optional<RuleNoLongerInForce> ruleNoLongerInForce(UUID determinationId) {
        return jdbc.sql("SELECT lc.rule_status, lc.rule_status_on FROM determination d LEFT JOIN LATERAL "
                        + reopenedByRuleStatus("CASE WHEN d.status = 'REOPENED' THEN d.id END") + " lc ON true WHERE d.id = :id")
                .param("id", determinationId)
                .query((rs, i) -> rs.getString("rule_status") == null ? null
                        : new RuleNoLongerInForce(rs.getString("rule_status"), rs.getObject("rule_status_on", java.time.LocalDate.class)))
                .optional();
    }

    private final JdbcClient jdbc;

    public DeterminationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID id, UUID tenantId, UUID programId, UUID jurisdictionId, UUID ruleVersionId, UUID assessmentId,
                       Outcome outcome, UUID signedBy, String versionsHash, List<UUID> courseVersionIds, List<UUID> pathwayGroupIds) {
        jdbc.sql("INSERT INTO determination (id, tenant_id, program_id, jurisdiction_id, rule_version_id, assessment_id, outcome, signed_by, versions_hash, created_by) "
                        + "VALUES (:id, :tenantId, :programId, :jurisdictionId, :ruleVersionId, :assessmentId, :outcome, :signedBy, :hash, :signedBy)")
                .param("id", id).param("tenantId", tenantId).param("programId", programId).param("jurisdictionId", jurisdictionId)
                .param("ruleVersionId", ruleVersionId).param("assessmentId", assessmentId).param("outcome", outcome.name())
                .param("signedBy", signedBy).param("hash", versionsHash).update();
        for (UUID courseVersionId : courseVersionIds) {
            jdbc.sql("INSERT INTO determination_course_version (determination_id, course_version_id, tenant_id, created_by) "
                            + "VALUES (:d, :cv, :tenantId, :by)")
                    .param("d", id).param("cv", courseVersionId).param("tenantId", tenantId).param("by", signedBy).update();
        }
        if (!pathwayGroupIds.isEmpty()) {
            jdbc.sql("INSERT INTO determination_pathway_group (determination_id, pathway_group_id, tenant_id, created_by) "
                            + "SELECT :d, g, :tenantId, :by FROM unnest(CAST(:groupIds AS uuid[])) AS g")
                    .param("d", id).param("tenantId", tenantId).param("by", signedBy)
                    .param("groupIds", pathwayGroupIds.stream().map(UUID::toString).toArray(String[]::new)).update();
        }
    }

    /** The groups the determination is locked to, ALL_OF first and then by label, as the pathway shows them. */
    public List<LockedPathwayGroup> lockedPathwayGroups(UUID determinationId) {
        return jdbc.sql("""
                SELECT g.id, g.catalog_year, g.label, g.kind, g.min_count, g.min_credits
                FROM determination_pathway_group dpg JOIN pathway_group g ON g.id = dpg.pathway_group_id
                WHERE dpg.determination_id = :d ORDER BY g.kind <> 'ALL_OF', g.label, g.id
                """).param("d", determinationId)
                .query((rs, i) -> new LockedPathwayGroup(rs.getObject("id", UUID.class), rs.getString("catalog_year"), rs.getString("label"),
                        GroupKind.valueOf(rs.getString("kind")), rs.getObject("min_count", Integer.class), rs.getBigDecimal("min_credits")))
                .list();
    }

    public boolean hasSigned(UUID assessmentId, UUID jurisdictionId) {
        return jdbc.sql("SELECT " + signedFor(":a", ":j"))
                .param("a", assessmentId).param("j", jurisdictionId).query(Boolean.class).single();
    }

    public boolean hasSignedForProgram(UUID programId, UUID jurisdictionId) {
        return jdbc.sql("SELECT count(*) FROM determination WHERE program_id = :p AND jurisdiction_id = :j AND status = 'SIGNED'")
                .param("p", programId).param("j", jurisdictionId).query(Long.class).single() > 0;
    }

    public List<Determination> findByProgram(UUID programId) {
        return jdbc.sql(SELECT + " WHERE d.program_id = :p ORDER BY d.signed_at DESC, d.id DESC")
                .param("p", programId).query(this::map).list();
    }

    public java.util.Optional<Determination> findById(UUID id) {
        return jdbc.sql(SELECT + " WHERE d.id = :id").param("id", id).query(this::map).optional();
    }

    private Determination map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        List<UUID> courseVersions = List.of((UUID[]) rs.getArray("course_version_ids").getArray());
        List<UUID> pathwayGroups = List.of((UUID[]) rs.getArray("pathway_group_ids").getArray());
        return new Determination(rs.getObject("id", UUID.class), rs.getObject("program_id", UUID.class), rs.getString("jurisdiction"),
                rs.getObject("jurisdiction_id", UUID.class), rs.getObject("rule_version_id", UUID.class), rs.getString("rule_version_label"),
                rs.getObject("assessment_id", UUID.class), Outcome.valueOf(rs.getString("outcome")), rs.getObject("signed_by", UUID.class),
                rs.getString("signed_by_name"), rs.getObject("signed_at", java.time.OffsetDateTime.class),
                DeterminationStatus.valueOf(rs.getString("status")), rs.getString("versions_hash"), courseVersions, pathwayGroups,
                rs.getObject("latest_ready_report_id", UUID.class), rs.getObject("latest_ready_report_at", java.time.OffsetDateTime.class));
    }

    /** Newest version of every course in the program: what the determination is locked to. */
    public List<UUID> currentCourseVersionIds(UUID programId) {
        return jdbc.sql("""
                SELECT DISTINCT ON (c.id) cv.id FROM course c JOIN course_version cv ON cv.course_id = c.id
                WHERE c.program_id = :p ORDER BY c.id, cv.created_at DESC, cv.id DESC
                """).param("p", programId).query(UUID.class).list().stream().sorted().collect(Collectors.toList());
    }
}
