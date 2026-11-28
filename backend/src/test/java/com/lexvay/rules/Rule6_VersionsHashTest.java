package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.determination.VersionsHash;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Product rule 6: the versions hash is deterministic, order-independent and sensitive to every id. */
class Rule6_VersionsHashTest {

    private static final UUID RULE = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID COURSE_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID COURSE_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID GROUP = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    @Test
    void deterministicAndOrderIndependent() {
        UUID rule = UUID.randomUUID();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID g1 = UUID.randomUUID();
        UUID g2 = UUID.randomUUID();
        String h1 = VersionsHash.compute(rule, List.of(a, b), List.of(g1, g2));
        String h2 = VersionsHash.compute(rule, List.of(b, a), List.of(g2, g1));
        assertThat(h1).isEqualTo(h2).matches("^[0-9a-f]{64}$");
        assertThat(VersionsHash.compute(UUID.randomUUID(), List.of(a, b), List.of(g1, g2))).as("rule version matters").isNotEqualTo(h1);
        assertThat(VersionsHash.compute(rule, List.of(a), List.of(g1, g2))).as("every course version matters").isNotEqualTo(h1);
        assertThat(VersionsHash.compute(rule, List.of(a, b), List.of(g1))).as("every pathway group matters").isNotEqualTo(h1);
        assertThat(VersionsHash.compute(rule, List.of(a, b), List.of(g1, UUID.randomUUID()))).as("a different group matters").isNotEqualTo(h1);
        assertThat(VersionsHash.compute(rule, List.of(), List.of(g1, g2))).isNotEqualTo(h1);
    }

    /**
     * D-664: a determination without pathway groups hashes exactly as before AC-1b. The expected values are the SHA-256 of
     * the material as the earlier code built it, "rule_version:" and "course_version:" lines joined by newlines, computed
     * outside this code base, so every stored hash still verifies.
     */
    @Test
    void aDeterminationWithoutGroupsHashesAsItDidBeforePathwaysWereLocked() {
        assertThat(VersionsHash.compute(RULE, List.of(COURSE_A, COURSE_B), List.of()))
                .isEqualTo("37c946c5bf1b3c3369938965742977ceed63245ac5900dd6a2ba40a021db8f85");
        assertThat(VersionsHash.compute(RULE, List.of(), List.of()))
                .isEqualTo("ec9c1f76d5be0ba4c0494466842ceb9d75d4dfbec0f3f74e2911433cba610ba3");
    }

    @Test
    void theGroupsAreAppendedAsPathwayGroupLines() {
        assertThat(VersionsHash.compute(RULE, List.of(COURSE_B, COURSE_A), List.of(GROUP)))
                .isEqualTo("5007eb35c4e53d226afa3815d5a368b222161a0a4c9a1a29065ab5d530bfffd3");
    }
}
