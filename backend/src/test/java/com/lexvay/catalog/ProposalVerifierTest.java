package com.lexvay.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.catalog.ProposalPayload.Hours;
import com.lexvay.catalog.ProposalPayload.TotalCredits;
import com.lexvay.document.DocumentPage;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Product rule 2 for proposals (AC-3): a fact stands only on a quote the verifier finds in the stored page; the rest is dropped and counted. */
class ProposalVerifierTest {

    final ModernCatalogProfile profile = new ModernCatalogProfile();

    @Test
    void everyCandidateOfEveryFixtureIsFoundInItsPageAtTheOffsetsItIsGiven() {
        for (String fixture : List.of("program-page.html", "course-pages.html", "degree-plan.txt", "department-requirements.html", "handbook-text-layer.txt",
                "catalog-course-page.html")) {
            List<DocumentPage> pages = CatalogFixtures.pages(fixture);
            List<Candidate> candidates = profile.profile(pages);

            ProposalVerifier.Result result = ProposalVerifier.verify(candidates, pages);

            assertThat(candidates).as(fixture).isNotEmpty();
            assertThat(result.dropped()).as(fixture).isZero();
            assertThat(result.verified()).as(fixture).hasSameSizeAs(candidates);
            for (ProposalVerifier.Verified fact : result.verified()) {
                String page = pages.get(fact.candidate().pageNumber() - 1).text();
                assertThat(page.substring(fact.charStart(), fact.charEnd())).isEqualTo(fact.exactQuote());
            }
        }
    }

    @Test
    void aForgedQuoteIsDroppedAndCounted() {
        List<DocumentPage> pages = CatalogFixtures.pagesOf("The degree requires a total of 60 semester credit hours.");
        List<Candidate> candidates = new ArrayList<>();
        candidates.add(new Candidate(ProposalKind.PROGRAM_TOTAL_CREDITS, new TotalCredits(new BigDecimal("60")), 1, "a total of 60 semester credit hours"));
        candidates.add(new Candidate(ProposalKind.PROGRAM_TOTAL_CREDITS, new TotalCredits(new BigDecimal("64")), 1, "a total of 64 semester credit hours"));
        candidates.add(new Candidate(ProposalKind.PRACTICUM_HOURS, new Hours(new BigDecimal("100")), 7, "a total of 60 semester credit hours"));

        ProposalVerifier.Result result = ProposalVerifier.verify(candidates, pages);

        assertThat(result.verified()).hasSize(1);
        assertThat(result.verified().get(0).candidate().payload()).isEqualTo(new TotalCredits(new BigDecimal("60")));
        assertThat(result.dropped()).isEqualTo(2);
    }

    @Test
    void aQuoteThatDiffersOnlyInWhiteSpaceIsStoredAsThePageHasIt() {
        List<DocumentPage> pages = CatalogFixtures.pagesOf("Practicum:\n100   hours of supervised work.");
        Candidate candidate = new Candidate(ProposalKind.PRACTICUM_HOURS, new Hours(new BigDecimal("100")), 1, "Practicum: 100 hours");

        ProposalVerifier.Result result = ProposalVerifier.verify(List.of(candidate), pages);

        assertThat(result.dropped()).isZero();
        assertThat(result.verified().get(0).exactQuote()).isEqualTo("Practicum:\n100   hours");
        assertThat(result.verified().get(0).charStart()).isZero();
    }
}
