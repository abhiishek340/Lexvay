package com.lexvay.change;

import com.lexvay.privacy.DocumentPrivacy;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ChangeEventRepository {

    /**
     * Change event {@code ce} touches program {@code p}: a new version of one of its courses ({@code c}), a
     * new rule version ({@code rn}) for one of its target jurisdictions and its license type, or a pathway group of
     * it ({@code pg}) that was added or retired, or a withdrawal of what its signed determinations cite (both ids of that event
     * are the program's), or a rule version of its license type and jurisdictions that went out of force (RULE_STATUS, like a new one).
     */
    public static final String AFFECTS_PROGRAM = """
            ((ce.kind = 'COURSE_VERSION' AND c.program_id = p.id)
             OR (ce.kind = 'PATHWAY' AND pg.program_id = p.id)
             OR (ce.kind = 'WITHDRAWAL' AND ce.new_id = p.id)
             OR (ce.kind IN ('RULE_VERSION', 'RULE_STATUS') AND rn.license_type = p.license_type
                 AND rn.jurisdiction_id IN (SELECT pj.jurisdiction_id FROM program_jurisdiction pj WHERE pj.program_id = p.id)))
            """;

    private static final RowMapper<ChangeEvent> ROW = (rs, i) -> new ChangeEvent(rs.getObject("id", UUID.class),
            ChangeKind.valueOf(rs.getString("kind")), rs.getObject("old_id", UUID.class), rs.getObject("new_id", UUID.class),
            ChangeStatus.valueOf(rs.getString("status")), rs.getObject("created_at", java.time.OffsetDateTime.class),
            rs.getObject("created_by", UUID.class));

    private static final RowMapper<ChangeEventView> VIEW = (rs, i) -> new ChangeEventView(rs.getObject("id", UUID.class),
            ChangeKind.valueOf(rs.getString("kind")), rs.getObject("old_id", UUID.class), rs.getObject("new_id", UUID.class),
            ChangeStatus.valueOf(rs.getString("status")), rs.getObject("created_at", java.time.OffsetDateTime.class),
            rs.getString("jurisdiction"), rs.getString("old_label"), rs.getString("new_label"), rs.getBoolean("approved"),
            rs.getString("course_code"), rs.getString("old_year"), rs.getString("new_year"), rs.getBoolean("has_doc"),
            rs.getObject("program_id", UUID.class), rs.getString("program_name"), rs.getString("group_label"), rs.getString("added_courses"),
            rs.getString("pathway_change") == null ? null : PathwayChange.valueOf(rs.getString("pathway_change")),
            rs.getString("export_id"), rs.getString("withdrawn_records"), rs.getString("rule_status"),
            rs.getObject("rule_status_on", LocalDate.class),
            List.of((UUID[]) rs.getArray("reopened").getArray()));

    private final JdbcClient jdbc;

    public ChangeEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID tenantId, ChangeKind kind, UUID oldId, UUID newId, UUID createdBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO change_event (id, tenant_id, kind, old_id, new_id, created_by) VALUES (:id, :tenantId, :kind, :oldId, :newId, :createdBy)")
                .param("id", id).param("tenantId", tenantId).param("kind", kind.name()).param("oldId", oldId).param("newId", newId)
                .param("createdBy", createdBy).update();
        return id;
    }

    /** The event of a pathway group that was added or retired; both ids name the group (V032). */
    public UUID insertPathway(UUID tenantId, UUID groupId, PathwayChange change, UUID createdBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO change_event (id, tenant_id, kind, old_id, new_id, pathway_change, created_by) "
                        + "VALUES (:id, :tenantId, 'PATHWAY', :groupId, :groupId, :change, :createdBy)")
                .param("id", id).param("tenantId", tenantId).param("groupId", groupId).param("change", change.name())
                .param("createdBy", createdBy).update();
        return id;
    }

    /**
     * The event of an academic sync that withdrew records the program's signed determinations cite; both ids name the program
     * (V036). {@code withdrawnIds} are the institution's ids of the cited courses and documents.
     */
    public UUID insertWithdrawal(UUID tenantId, UUID programId, String exportId, UUID syncId, List<String> withdrawnIds, UUID createdBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO change_event (id, tenant_id, kind, old_id, new_id, export_id, academic_sync_id, withdrawn_ids, created_by) "
                        + "VALUES (:id, :tenantId, 'WITHDRAWAL', :programId, :programId, :exportId, :syncId, CAST(:withdrawnIds AS text[]), :createdBy)")
                .param("id", id).param("tenantId", tenantId).param("programId", programId).param("exportId", exportId)
                .param("syncId", syncId).param("withdrawnIds", withdrawnIds.toArray(String[]::new)).param("createdBy", createdBy).update();
        return id;
    }

    /**
     * The event of a rule version that is out of force while signed determinations cite it; both ids name the version. {@code cause}
     * is the recorded legal status that is not final, or EXPIRED, {@code on} the date it applies from, and {@code statusRowId} the
     * status row it rests on, null when the version's creation values carry the date (V040).
     */
    public UUID insertRuleStatus(UUID tenantId, UUID ruleVersionId, String cause, LocalDate on, UUID statusRowId, UUID createdBy) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO change_event (id, tenant_id, kind, old_id, new_id, rule_status, rule_status_on, rule_version_status_id, created_by) "
                        + "VALUES (:id, :tenantId, 'RULE_STATUS', :ruleVersionId, :ruleVersionId, :cause, :on, :statusRowId, :createdBy)")
                .param("id", id).param("tenantId", tenantId).param("ruleVersionId", ruleVersionId).param("cause", cause).param("on", on)
                .param("statusRowId", statusRowId).param("createdBy", createdBy).update();
        return id;
    }

    /** The programs that own the given determinations, in id order, from one statement. */
    public List<UUID> programsOf(List<UUID> determinationIds) {
        if (determinationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("SELECT DISTINCT program_id FROM determination WHERE id IN (:ids) ORDER BY program_id")
                .param("ids", determinationIds).query(UUID.class).list();
    }

    public Optional<ChangeEvent> findById(UUID id) {
        return jdbc.sql("SELECT id, kind, old_id, new_id, status, created_at, created_by FROM change_event WHERE id = :id")
                .param("id", id).query(ROW).optional();
    }

    public void markHandled(UUID id) {
        jdbc.sql("UPDATE change_event SET status = 'HANDLED' WHERE id = :id").param("id", id).update();
    }

    public List<ChangeEventView> findViews() {
        return views("", Map.of());
    }

    public Optional<ChangeEventView> findViewById(UUID id) {
        return views("WHERE ce.id = :id", Map.of("id", id)).stream().findFirst();
    }

    /** Open events that touch the program ({@link #AFFECTS_PROGRAM}). */
    public List<ChangeEventView> findOpenViewsForProgram(UUID programId) {
        return views("WHERE ce.status = 'OPEN' AND EXISTS (SELECT 1 FROM program p WHERE p.id = :programId AND "
                + AFFECTS_PROGRAM + ")", Map.of("programId", programId));
    }

    /** One statement for any number of events: what each affects is joined in, not looked up per event. */
    private List<ChangeEventView> views(String where, Map<String, Object> params) {
        var spec = jdbc.sql("""
                SELECT ce.id, ce.kind, ce.old_id, ce.new_id, ce.status, ce.created_at,
                       rj.code AS jurisdiction, ro.label AS old_label, rn.label AS new_label,
                       (rn.requirements_approved_at IS NOT NULL) AS approved,
                       c.code AS course_code, co.catalog_year AS old_year, cn.catalog_year AS new_year,
                       EXISTS (SELECT 1 FROM document d JOIN document_page p ON p.document_id = d.id
                               WHERE d.course_version_id = cn.id AND %s) AS has_doc,
                       pr.id AS program_id, pr.name AS program_name, pg.label AS group_label, ce.pathway_change, ce.export_id,
                       ce.rule_status, ce.rule_status_on,
                       (SELECT string_agg(ac.code, ', ' ORDER BY ac.code) FROM pathway_group_course m JOIN course ac ON ac.id = m.course_id
                        WHERE ce.pathway_change = 'COURSE_ADDED' AND m.group_id = pg.id
                          AND NOT EXISTS (SELECT 1 FROM pathway_group_course o WHERE o.group_id = pg.replaces_group_id AND o.course_id = m.course_id)) AS added_courses,
                       (SELECT string_agg(w.label, ', ' ORDER BY w.label) FROM (
                            SELECT wc.code AS label FROM academic_tombstone t JOIN course wc ON wc.id = t.entity_id
                            WHERE t.source_id = sy.source_id AND t.kind = 'COURSE' AND t.external_id = ANY(ce.withdrawn_ids)
                            UNION ALL
                            SELECT wd.filename FROM academic_tombstone t JOIN document wd ON wd.id = t.entity_id
                            WHERE t.source_id = sy.source_id AND t.kind = 'DOCUMENT' AND t.external_id = ANY(ce.withdrawn_ids)) w) AS withdrawn_records,
                       ARRAY(SELECT r.id FROM (
                                 SELECT d.id, d.signed_at FROM determination d
                                 WHERE ce.kind = 'RULE_VERSION' AND d.rule_version_id = ce.old_id AND d.status = 'REOPENED'
                                 UNION ALL
                                 SELECT d.id, d.signed_at FROM determination d
                                 JOIN determination_course_version dcv ON dcv.determination_id = d.id
                                 WHERE ce.kind = 'COURSE_VERSION' AND dcv.course_version_id = ce.old_id AND d.status = 'REOPENED'
                                 UNION ALL
                                 SELECT d.id, d.signed_at FROM determination d
                                 WHERE ((ce.kind IN ('PATHWAY', 'WITHDRAWAL') AND d.program_id = pr.id)
                                        OR (ce.kind = 'RULE_STATUS' AND d.rule_version_id = ce.old_id))
                                   AND d.status = 'REOPENED'
                                   AND EXISTS (SELECT 1 FROM audit_log a WHERE a.entity_id = d.id AND a.action = 'DETERMINATION_REOPENED'
                                               AND a.detail ->> 'changeEventId' = CAST(ce.id AS text))) r
                             ORDER BY r.signed_at) AS reopened
                FROM change_event ce
                LEFT JOIN rule_version ro ON ce.kind IN ('RULE_VERSION', 'RULE_STATUS') AND ro.id = ce.old_id
                LEFT JOIN rule_version rn ON ce.kind IN ('RULE_VERSION', 'RULE_STATUS') AND rn.id = ce.new_id
                LEFT JOIN jurisdiction rj ON rj.id = rn.jurisdiction_id
                LEFT JOIN course_version co ON ce.kind = 'COURSE_VERSION' AND co.id = ce.old_id
                LEFT JOIN course_version cn ON ce.kind = 'COURSE_VERSION' AND cn.id = ce.new_id
                LEFT JOIN course c ON c.id = cn.course_id
                LEFT JOIN pathway_group pg ON ce.kind = 'PATHWAY' AND pg.id = ce.new_id
                LEFT JOIN academic_sync sy ON ce.kind = 'WITHDRAWAL' AND sy.id = ce.academic_sync_id
                LEFT JOIN program pr ON pr.id = CASE WHEN ce.kind = 'WITHDRAWAL' THEN ce.new_id ELSE pg.program_id END
                """.formatted(DocumentPrivacy.released("d")) + where + " ORDER BY ce.created_at DESC, ce.id DESC");
        params.forEach(spec::param);
        return spec.query(VIEW).list();
    }
}
