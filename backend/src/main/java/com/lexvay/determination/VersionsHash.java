package com.lexvay.determination;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Product rule 6: SHA-256 over the rule version id, the sorted course version ids (D-056) and the sorted pathway group
 * ids (D-664). Anyone can recompute it from the stored determination to prove which versions were signed. The group
 * lines are appended only when there are groups, so a determination without any hashes exactly as it did before
 * AC-1b and every stored hash still verifies.
 */
public final class VersionsHash {

    private VersionsHash() {
    }

    public static String compute(UUID ruleVersionId, Collection<UUID> courseVersionIds, Collection<UUID> pathwayGroupIds) {
        String material = "rule_version:" + ruleVersionId + "\n" + lines("course_version:", courseVersionIds)
                + (pathwayGroupIds.isEmpty() ? "" : "\n" + lines("pathway_group:", pathwayGroupIds));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String lines(String prefix, Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).sorted().map(id -> prefix + id).collect(Collectors.joining("\n"));
    }
}
