package de.tum.cit.aet.hephaestus.mentoring.spi;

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
    void shouldDropOnlySpacesAndAByteOrderMarkAtTheEdges() {
        assertThat(PracticePageCards.normalized("\uFEFF  Mixed\u00A0Case\t“Quote”  "))
                .isEqualTo("mixed case \"quote\"");
    }
}
