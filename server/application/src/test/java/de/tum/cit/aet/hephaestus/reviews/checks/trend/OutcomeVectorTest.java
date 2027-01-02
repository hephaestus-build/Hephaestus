package de.tum.cit.aet.hephaestus.reviews.checks.trend;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutcomeVectorTest {

    @Test
    void shouldMapEveryOutcomeToTheSharedUiContract() {
        assertThat(OutcomeVector.of(CheckOutcome.MET)).isEqualTo(new OutcomeVector(1, 0, 0, 0));
        assertThat(OutcomeVector.of(CheckOutcome.NOT_MET)).isEqualTo(new OutcomeVector(0, 1, 0, 0));
        assertThat(OutcomeVector.of(CheckOutcome.DOES_NOT_APPLY)).isEqualTo(new OutcomeVector(0, 0, 1, 0));
        assertThat(OutcomeVector.of(CheckOutcome.COULD_NOT_DETERMINE)).isEqualTo(new OutcomeVector(0, 0, 0, 1));
    }
}
