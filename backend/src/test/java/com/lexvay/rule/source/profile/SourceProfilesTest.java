package com.lexvay.rule.source.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.document.ExtractedPage;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The address decides the profile, in a fixed order, and a source nothing knows is read as before (RG-3, D-577). */
class SourceProfilesTest {

    private final SourceProfiles profiles = new SourceProfiles(new UtahCodeSectionProfile(), new UtahAdminRuleProfile(),
            new UtahBulletinFilingProfile(), new UtahDoplPageProfile(), new GenericPageProfile());

    @ParameterizedTest(name = "{0} is read by {1}")
    @CsvSource(delimiter = ' ', value = {
            "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.html utah-code-section-2",
            "https://le.utah.gov/xcode/Title58/Chapter60/C58-60-S405_2026050620260701.html utah-code-section-2",
            "https://le.utah.gov/xcode/Title58/Chapter60/58-60-S405.pdf utah-code-section-2",
            "https://adminrules.utah.gov/public/rule/R156-60e/Current%20Rules utah-admin-rule-2",
            "https://dopl.utah.gov/wp-content/uploads/2025/07/R156-60e-Synthetic-Rule.pdf utah-bulletin-filing-2",
            "https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-proposed-rule-r156-60e-99999.pdf utah-bulletin-filing-2",
            "https://commerce.utah.gov/dopl/synthetic-counseling/apply-for-a-license/synthetic-counselor/ utah-dopl-page-1",
            "https://dopl.utah.gov/synthetic-counseling/apply-for-a-license/synthetic-counselor utah-dopl-page-1",
            "https://commerce.utah.gov/dopl/synthetic-counseling/laws-and-rules/ GENERIC",
            "https://rules.utah.gov/publicat/bulletin/2099/20990101/99999.htm utah-bulletin-filing-2",
            "https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-filing-r156-60e.pdf utah-bulletin-filing-2",
            "https://commerce.utah.gov/wp-content/uploads/2099/01/synthetic-application.pdf GENERIC",
            "https://dopl.utah.gov/wp-content/uploads/2025/07/Synthetic-Application-Form.pdf GENERIC",
            "https://dopl.utah.gov/ GENERIC",
            "https://le.utah.gov/bills/ GENERIC",
            "https://rules.utah.gov/ GENERIC",
            "https://commerce.utah.gov/ GENERIC",
            "https://example.test/xcode/Title58/Chapter60/58-60-S405.html GENERIC",
            "https://rules.example.test/rules.pdf GENERIC"})
    void eachAddressIsReadByTheProfileThatKnowsItAndByTheGenericOneOtherwise(String url, String expected) {
        assertThat(profiles.select(URI.create(url)).name()).isEqualTo(expected);
    }

    @Test
    void aHostIsMatchedWhateverItsCase() {
        assertThat(profiles.select(URI.create("https://LE.Utah.Gov/xcode/Title58/Chapter60/58-60-S405.html")).name())
                .isEqualTo("utah-code-section-2");
    }

    @Test
    void aPathThatWalksOutOfTheKnownFolderIsNotInIt() {
        assertThat(profiles.select(URI.create("https://le.utah.gov/xcode/../bills/")).name()).isEqualTo("GENERIC");
    }

    @Test
    void theGenericProfileKeepsTheWholeTextAndReadsNothingFromIt() {
        List<ExtractedPage> pages = UtahFixtures.pages("code-section.html");

        Profiled profiled = profiles.select(URI.create("https://rules.example.test/rule.html")).profile(
                URI.create("https://rules.example.test/rule.html"), pages, LocalDate.of(2026, 11, 28));

        assertThat(profiled.operativeText()).isEqualTo(UtahFixtures.storedText(pages));
        assertThat(profiled.identifiers()).isEmpty();
        assertThat(profiled.hints()).as("even a page that states an effective date").isEmpty();
        assertThat(profiled.versionKey()).isNull();
        assertThat(profiled.suggestedStatus()).isNull();
    }
}
