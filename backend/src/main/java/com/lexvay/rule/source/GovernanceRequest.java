package com.lexvay.rule.source;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The whole governance of a source, as an administrator states it (RG-2, D-566). Nothing is merged: what is not listed
 * is removed. Hosts are host names or IP literals without port, compared in lower case. The one exception is the pair of
 * safeguards {@code operativeMarker} and {@code minOperativeChars} (LAW-2, D-802): a request that does not mention them
 * leaves them as they are, so a client that predates them cannot switch a safeguard off by editing something else; an empty
 * marker and a minimum of 0 remove them.
 */
public record GovernanceRequest(
        @NotNull AuthorityClass authorityClass,
        @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 255) @Pattern(regexp = "^([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+\\])$") String> allowedHosts,
        @NotNull @Size(max = 20) List<@NotBlank @Size(max = 500) @Pattern(regexp = "^/\\S*$") String> allowedPathPrefixes,
        @NotNull @Size(max = 20) List<@NotBlank @Size(max = 200) String> expectedIdentifiers,
        @NotNull AccessStatus accessStatus,
        @Size(max = 2000) String accessNote,
        UUID ownerUserId,
        @Size(max = 200) String operativeMarker,
        @Min(0) @Max(10_000_000) Integer minOperativeChars) {

    /** The governance this request states for a source that has none yet. */
    SourceGovernance governance() {
        return governance(null);
    }

    /** The governance this request states, with the safeguards of {@code current} (null: none) for the two it does not mention. */
    SourceGovernance governance(SourceGovernance current) {
        String marker = operativeMarker == null ? current == null ? null : current.operativeMarker()
                : operativeMarker.isBlank() ? null : operativeMarker.strip();
        Integer minimum = minOperativeChars == null ? current == null ? null : current.minOperativeChars()
                : minOperativeChars == 0 ? null : minOperativeChars;
        return new SourceGovernance(authorityClass, allowedHosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).distinct().toList(),
                allowedPathPrefixes.stream().distinct().toList(), expectedIdentifiers.stream().map(String::strip).distinct().toList(),
                accessStatus, accessNote == null || accessNote.isBlank() ? null : accessNote.strip(), ownerUserId, marker, minimum);
    }
}
