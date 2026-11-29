package com.lexvay.rule.source;

import java.net.URI;
import java.util.List;
import java.util.UUID;

/**
 * How a source is governed (RG-2): what it is, where it may be fetched from, what its text must contain, whether a
 * person permitted fetching it, and who looks after it. {@code operativeMarker} is text that occurs only in the operative text
 * of the source (a subsection marker, for example) and {@code minOperativeChars} the least length operative text has: a page
 * that lacks either is a shell or an error page, and is never reported as unchanged (LAW-2, D-802); null states none.
 * {@code accessNote} records the terms and robots findings; who
 * wrote it and when is in the audit trail.
 */
public record SourceGovernance(AuthorityClass authorityClass, List<String> allowedHosts, List<String> allowedPathPrefixes,
                               List<String> expectedIdentifiers, AccessStatus accessStatus, String accessNote,
                               UUID ownerUserId, String operativeMarker, Integer minOperativeChars) {

    /** What a source starts with: its own host, class OTHER, access not reviewed. */
    public static SourceGovernance initial(String host) {
        return new SourceGovernance(AuthorityClass.OTHER, List.of(host), List.of(), List.of(), AccessStatus.UNREVIEWED, null, null, null, null);
    }

    public FetchScope scope() {
        return new FetchScope(allowedHosts, allowedPathPrefixes);
    }

    /** @throws IllegalArgumentException when the source's own address is outside what is allowed, so it could never be fetched */
    void requireToAllow(URI url) {
        if (!allowedHosts.contains(FetchScope.hostOf(url))) {
            throw new IllegalArgumentException("The allowed hosts must include " + FetchScope.hostOf(url) + ", the host of this source");
        }
        if (!allowedPathPrefixes.isEmpty() && allowedPathPrefixes.stream().noneMatch(FetchScope.path(url)::startsWith)) {
            throw new IllegalArgumentException("The allowed paths must include a prefix of " + FetchScope.path(url) + ", the path of this source");
        }
    }
}
