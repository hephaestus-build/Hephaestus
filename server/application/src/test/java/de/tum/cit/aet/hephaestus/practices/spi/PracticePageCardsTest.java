package de.tum.cit.aet.hephaestus.practices.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PracticePageCardsTest {
    @Test
    void shouldSupportAPatternOnlyAcrossTwoPiecesOfWork() {
        assertThat(PracticePageCards.supportsPattern(0)).isFalse();
        assertThat(PracticePageCards.supportsPattern(1)).isFalse();
        assertThat(PracticePageCards.supportsPattern(2)).isTrue();
        assertThat(PracticePageCards.supportsPattern(5)).isTrue();
    }

    @Test
    void shouldAddressOnePracticeOnlyWhenEveryBasisIsTheCardsOwn() {
        assertThat(PracticePageCards.addressesOnePractice("tests", List.of("tests", "tests")))
                .isTrue();
        assertThat(PracticePageCards.addressesOnePractice("tests", List.of())).isTrue();
        assertThat(PracticePageCards.addressesOnePractice("tests", List.of("tests", "naming")))
                .isFalse();
    }

    /** Each part is within its own bound, but the page stores one text. */
    @Test
    void shouldFitOnlyWhenTheRenderedCardIsWithinTheStoredBound() {
        assertThat(PracticePageCards.fits("A pattern", "b".repeat(6000), "n".repeat(1500)))
                .isTrue();
        assertThat(PracticePageCards.fits("A pattern", "b".repeat(7000), "n".repeat(1500)))
                .isFalse();
    }

    @Test
    void shouldFindACopiedQuoteWhateverItsCaseQuotationMarksOrSpacing() {
        String quote = "Return “early” when the list is empty";
        String body = "In several changes you wrote:  return \"EARLY\"\nwhen the   list is empty. Try a guard clause.";

        assertThat(PracticePageCards.copiesCurrentQuote(body, List.of(quote))).isTrue();
    }

    @Test
    void shouldIgnoreAQuoteTooShortToBeOneItemsWords() {
        // Nine characters after normalization: too common to say that the card copies the current work.
        assertThat(PracticePageCards.copiesCurrentQuote("The tests are missing here.", List.of(" tests  are\uFEFF")))
                .isFalse();
        assertThat(PracticePageCards.copiesCurrentQuote("Some body text.", List.of("", "  ")))
                .isFalse();
    }

    @Test
    void shouldNotFindAQuoteTheBodyDoesNotContain() {
        assertThat(PracticePageCards.copiesCurrentQuote(
                        "Name each test after the behavior it checks.", List.of("assertEquals(expected, actual)")))
                .isFalse();
    }

    @Test
    void shouldDropOnlySpacesAndAByteOrderMarkAtTheEdges() {
        assertThat(PracticePageCards.normalized("\uFEFF  Mixed\u00A0Case\t“Quote”  "))
                .isEqualTo("mixed case \"quote\"");
    }
}
