package com.lexvay.catalog;

import com.lexvay.catalog.Proposal.Applied;
import com.lexvay.catalog.Proposal.Decision;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Proposals with their decision and what the decision made, each read in one statement. Rows are only ever added (product
 * rule 5): a proposal, then at most one decision of it, then the records the decision made or found.
 */
@Repository
public class ProposalRepository {

    private static final TypeReference<List<Applied>> APPLIED = new TypeReference<>() { };

    private static final String SELECT = """
            SELECT p.id, p.program_id, p.document_id, d.filename, p.page_number, p.kind, p.payload::text AS payload, p.quote,
                   p.char_start, p.char_end, p.parser_version, p.created_at,
                   x.decision, x.reason, x.decided_by, u.display_name AS decided_by_name, x.decided_at,
                   (SELECT coalesce(jsonb_agg(jsonb_build_object('kind', e.entity_kind, 'id', e.entity_id, 'effect', e.outcome)
                                             ORDER BY e.entity_kind, e.entity_id), '[]')::text
                    FROM academic_proposal_entity e WHERE e.proposal_id = p.id) AS applied
            FROM academic_proposal p
            JOIN document d ON d.id = p.document_id
            LEFT JOIN academic_proposal_decision x ON x.proposal_id = p.id
            LEFT JOIN app_user u ON u.id = x.decided_by
            """;

    /** The proposals of program {@code :program}, oldest first; served by {@code academic_proposal_program_idx}. Public so the index-usage check can run {@code EXPLAIN} on it. */
    public static final String LIST = SELECT + " WHERE p.program_id = :program ORDER BY p.created_at, p.id";

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final RowMapper<Proposal> row;

    public ProposalRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.row = (rs, i) -> new Proposal(rs.getObject("id", UUID.class), rs.getObject("program_id", UUID.class),
                rs.getObject("document_id", UUID.class), rs.getString("filename"), rs.getInt("page_number"),
                ProposalKind.valueOf(rs.getString("kind")), json.readTree(rs.getString("payload")), rs.getString("quote"),
                rs.getInt("char_start"), rs.getInt("char_end"), rs.getString("parser_version"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("decision") == null ? null : new Decision(Proposal.Outcome.valueOf(rs.getString("decision")), rs.getString("reason"),
                        rs.getObject("decided_by", UUID.class), rs.getString("decided_by_name"), rs.getObject("decided_at", OffsetDateTime.class)),
                json.readValue(rs.getString("applied"), APPLIED));
    }

    /** One statement for the program's proposals with their decisions and what the decisions made. */
    public List<Proposal> findByProgram(UUID programId) {
        return jdbc.sql(LIST).param("program", programId).query(row).list();
    }

    public Optional<Proposal> findById(UUID id) {
        return jdbc.sql(SELECT + " WHERE p.id = :id").param("id", id).query(row).optional();
    }

    /** Adds a proposal unless the same reading of the same page already made it; the number of rows added, 0 or 1. */
    public int insert(UUID tenantId, UUID programId, UUID documentId, ProposalVerifier.Verified fact, String parserVersion, UUID createdBy) {
        return jdbc.sql("INSERT INTO academic_proposal (tenant_id, program_id, document_id, page_number, kind, payload, quote, char_start, "
                        + "char_end, parser_version, created_by) "
                        + "VALUES (:tenantId, :programId, :documentId, :pageNumber, :kind, :payload, :quote, :charStart, :charEnd, :parserVersion, :createdBy) "
                        + "ON CONFLICT ON CONSTRAINT academic_proposal_unique_reading DO NOTHING")
                .param("tenantId", tenantId).param("programId", programId).param("documentId", documentId)
                .param("pageNumber", fact.candidate().pageNumber()).param("kind", fact.candidate().kind().name())
                .param("payload", json.writeValueAsString(fact.candidate().payload()), Types.OTHER)
                .param("quote", fact.exactQuote()).param("charStart", fact.charStart()).param("charEnd", fact.charEnd())
                .param("parserVersion", parserVersion).param("createdBy", createdBy).update();
    }

    public void insertDecision(UUID tenantId, UUID proposalId, Proposal.Outcome outcome, String reason, UUID decidedBy) {
        jdbc.sql("INSERT INTO academic_proposal_decision (proposal_id, tenant_id, decision, reason, decided_by) "
                        + "VALUES (:proposalId, :tenantId, :decision, :reason, :decidedBy)")
                .param("proposalId", proposalId).param("tenantId", tenantId).param("decision", outcome.name())
                .param("reason", reason).param("decidedBy", decidedBy).update();
    }

    public void insertApplied(UUID tenantId, UUID proposalId, List<Applied> applied) {
        for (Applied entity : applied) {
            jdbc.sql("INSERT INTO academic_proposal_entity (proposal_id, tenant_id, entity_kind, entity_id, outcome) "
                            + "VALUES (:proposalId, :tenantId, :kind, :id, :effect)")
                    .param("proposalId", proposalId).param("tenantId", tenantId).param("kind", entity.kind().name())
                    .param("id", entity.id()).param("effect", entity.effect().name()).update();
        }
    }
}
