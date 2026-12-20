package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.Severity;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamReviewObservations;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A host's wire lists the port's names, so a rename of these enums must fail here first. */
@Tag("unit")
class TeamReviewObservationsNamesTest {

    @Test
    void shouldNameExactlyTheValuesOfTheReviewStatusTheResultOutcomeAndTheSeverity() {
        assertThat(TeamReviewObservations.STATUSES).isEqualTo(names(ReviewStatus.values()));
        assertThat(TeamReviewObservations.OUTCOMES).isEqualTo(names(ResultOutcome.values()));
        assertThat(TeamReviewObservations.SEVERITIES).isEqualTo(names(Severity.values()));
    }

    @Test
    void shouldNameExactlyTheReviewStatusesThatDoNotReopenAsClosed() {
        assertThat(TeamReviewObservations.CLOSED_STATUSES)
                .isEqualTo(names(Arrays.stream(ReviewStatus.values())
                        .filter(ReviewStatus::isTerminal)
                        .toArray(ReviewStatus[]::new)));
    }

    private static Set<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
