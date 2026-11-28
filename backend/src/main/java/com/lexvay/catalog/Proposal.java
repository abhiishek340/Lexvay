package com.lexvay.catalog;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * A fact a catalog page appears to state, with the page text it rests on and, once a person has looked at it, the decision
 * and what the decision made. {@code payload} is the parsed fact; {@code quote} is the exact text of page
 * {@code pageNumber} that {@code charStart} to {@code charEnd} points to (product rule 2).
 */
public record Proposal(UUID id, UUID programId, UUID documentId, String filename, int pageNumber, ProposalKind kind,
                       JsonNode payload, String quote, int charStart, int charEnd, String parserVersion,
                       OffsetDateTime createdAt, Decision decision, List<Applied> applied) {

    public enum Outcome { ACCEPTED, REJECTED }

    public enum EntityKind { COURSE, PATHWAY_GROUP, PROGRAM_FACT }

    /** CREATED: the decision made it. MATCHED: it was already recorded with the same content, and nothing was written. */
    public enum Effect { CREATED, MATCHED }

    public record Decision(Outcome outcome, String reason, UUID decidedBy, String decidedByName, OffsetDateTime decidedAt) {
    }

    public record Applied(EntityKind kind, UUID id, Effect effect) {
    }
}
