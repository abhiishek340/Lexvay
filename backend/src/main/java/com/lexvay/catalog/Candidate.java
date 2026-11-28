package com.lexvay.catalog;

/** What a {@link CatalogProfile} read from a page, before its quote is checked against the stored text. */
public record Candidate(ProposalKind kind, ProposalPayload payload, int pageNumber, String quote) {
}
