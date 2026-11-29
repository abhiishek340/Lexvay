package com.lexvay.rule.source;

import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * A registry file as an administrator imports it (RG-3): the sources of one pathway, each stating where it is, how it is
 * governed, and how the address was found. It holds addresses and governance, never rule text.
 *
 * @param registry the name of the registry, recorded in the audit entry of the import
 */
public record SourceRegistryFile(String registry, List<Entry> sources) {

    /** The note stored with an imported source: what was found about its access, and how its address was found. */
    static final String PROVENANCE_LABEL = " Provenance: ";

    /**
     * One source of the file. {@code accessNote} and {@code provenance} are both required: a source whose address came
     * from a search says so in its note, and where it was seen or that it is a pattern in its provenance.
     */
    public record Entry(String jurisdictionCode, String licenseType, String label, String url, Integer checkIntervalHours,
                        AuthorityClass authorityClass, List<String> allowedHosts, List<String> allowedPathPrefixes,
                        List<String> expectedIdentifiers, AccessStatus accessStatus, @NotBlank String accessNote,
                        @NotBlank String provenance, String operativeMarker, Integer minOperativeChars) {

        CreateRuleSourceRequest request() {
            return new CreateRuleSourceRequest(jurisdictionCode, licenseType, label, url, checkIntervalHours);
        }

        /** The governance as the file states it, with the provenance appended to the access note. */
        GovernanceRequest governance() {
            return new GovernanceRequest(authorityClass, allowedHosts, allowedPathPrefixes, expectedIdentifiers, accessStatus,
                    accessNote == null || provenance == null ? accessNote : accessNote.strip() + PROVENANCE_LABEL + provenance.strip(), null,
                    operativeMarker, minOperativeChars);
        }
    }
}
