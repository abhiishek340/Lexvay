package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.net.URI;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The administrative rule profile on a synthetic rule page (RG-3, D-577). Nothing here is the text of any Utah rule. */
class UtahAdminRuleProfileTest {

    private static final String RULE = "https://adminrules.utah.gov/public/rule/R156-60e/Current%20Rules";
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    private final UtahAdminRuleProfile profile = new UtahAdminRuleProfile();

    @Test
    void handlesTheRuleSiteAndTheBoardsRulePdfsButNotItsOtherPages() {
        assertThat(profile.handles(URI.create(RULE))).isTrue();
        assertThat(profile.handles(URI.create("https://dopl.utah.gov/wp-content/uploads/2025/07/R156-60e-Synthetic-Rule.pdf"))).isTrue();
        assertThat(profile.handles(URI.create("https://dopl.utah.gov/"))).isFalse();
        assertThat(profile.handles(URI.create("https://dopl.utah.gov/wp-content/uploads/2025/07/Synthetic-Application-Form.pdf"))).isFalse();
        assertThat(profile.handles(URI.create("https://example.test/public/rule/R156-60e/Current%20Rules"))).isFalse();
    }

    @Test
    void theOperativeTextKeepsTheSectionHeadingsAndTheKeyAndAuthorizingLines() {
        Profiled profiled = UtahFixtures.profile(profile, RULE, "admin-rule.html", TODAY);

        assertThat(profiled.operativeText().lines()).containsExactly(
                "R156-60e. Synthetic Mental Health Rule.",
                "R156-60e-101. Synthetic Title.",
                "This synthetic rule is invented for a test.",
                "R156-60e-302. Synthetic Qualifications.",
                "(1) A synthetic applicant shall complete 30 synthetic hours of study.",
                "Adopted: 12/15/2098",
                "Effective Date: 01/01/2099",
                "KEY: synthetic, fictional",
                "Date of Last Change: 2098-12-31",
                "Authorizing, and Implemented or Interpreted Law: 58-1-106(1)(a); 58-60-205");
    }

    @Test
    void itFindsTheRuleAndSectionNumbersAndTheCodeSectionsTheAuthorizingLineCites() {
        Profiled profiled = UtahFixtures.profile(profile, RULE, "admin-rule.html", TODAY);

        assertThat(profiled.identifiers()).containsExactly("R156-60e", "R156-60e-101", "R156-60e-302", "58-1-106", "58-60-205");
    }

    @Test
    void theDateOfLastChangeIsTheVersionLabelAsWritten() {
        assertThat(UtahFixtures.profile(profile, RULE, "admin-rule.html", TODAY).versionKey()).isEqualTo("2098-12-31");
    }

    @Test
    void anAdoptedLineAndAnEffectiveDateLineAreHintsAndTheLastChangeLineIsNot() {
        Profiled profiled = UtahFixtures.profile(profile, RULE, "admin-rule.html", TODAY);

        assertThat(profiled.hints()).extracting(DateHint::kind, DateHint::date, DateHint::quote).containsExactly(
                tuple(HintKind.ADOPTED, LocalDate.of(2098, 12, 15), "Adopted: 12/15/2098"),
                tuple(HintKind.EFFECTIVE, LocalDate.of(2099, 1, 1), "Effective Date: 01/01/2099"));
    }
}
