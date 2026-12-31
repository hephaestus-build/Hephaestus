package de.tum.cit.aet.hephaestus.reviews.problem;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.problem.ProblemStates.Placed;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@NullMarked
@Tag("unit")
class ProblemStatesTest {

    private static final Instant START = Instant.parse("2026-12-30T08:00:00Z");

    /** A sighting of the review that was ordered {@code minute} minutes after the start. */
    private static Placed sighting(int minute, boolean seen, String revision, @Nullable String workflow) {
        var at = START.plusSeconds(60L * minute);
        return new Placed(UUID.randomUUID(), seen, revision, workflow, new ReviewOrder(at, at, UUID.randomUUID()));
    }

    @Test
    void shouldHaveNoStateWhenNoResultSightsTheProblem() {
        assertThat(ProblemStates.of(List.of())).isEmpty();
    }

    @Test
    void shouldBeOpenWhenTheNewestSightingSawIt() {
        assertThat(ProblemStates.of(List.of(sighting(1, true, "a", "style")))).contains(ProblemState.OPEN);
    }

    @Test
    void shouldBeRepairedWhenALaterRevisionNoLongerShowsIt() {
        var sightings = List.of(sighting(1, true, "a", "style"), sighting(2, false, "b", "style"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldBeWithdrawnWhenAnotherLookAtTheSameRevisionNoLongerShowsIt() {
        var sightings = List.of(sighting(1, true, "a", "style"), sighting(2, false, "a", "style"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.WITHDRAWN);
    }

    @Test
    void shouldBeOpenAgainWhenALaterResultSeesARepairedProblem() {
        var sightings = List.of(
                sighting(1, true, "a", "style"), sighting(2, false, "b", "style"), sighting(3, true, "c", "style"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldStayOpenWhenOnlyOneOfTwoWorkflowsNoLongerSeesIt() {
        var sightings = List.of(
                sighting(1, true, "a", "style"), sighting(2, true, "a", "security"), sighting(3, false, "b", "style"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldBeRepairedWhenEachWorkflowThatSawItNoLongerDoes() {
        var sightings = List.of(
                sighting(1, true, "a", "style"),
                sighting(2, true, "a", "security"),
                sighting(3, false, "b", "style"),
                sighting(4, false, "b", "security"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldLetAnyWorkflowRepairAProblemThatAResultWithoutWorkflowSaw() {
        var sightings = List.of(sighting(1, true, "a", null), sighting(2, false, "b", "style"));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldBeOpenWhenAResultWithoutWorkflowSeesItAfterAWorkflowDidNot() {
        var sightings = List.of(
                sighting(1, true, "a", "style"), sighting(2, false, "b", "style"), sighting(3, true, "c", null));

        assertThat(ProblemStates.of(sightings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldNameTheNewestSeenSightingAsDecidingWhileTheProblemIsOpen() {
        var older = sighting(1, true, "a", "style");
        var newer = sighting(2, true, "a", "security");
        var notSeen = sighting(3, false, "b", "style");

        assertThat(ProblemStates.deciding(List.of(older, newer, notSeen))).contains(newer);
    }

    @Test
    void shouldNameTheNewestSightingAsDecidingWhenNoWorkflowSeesTheProblem() {
        var seen = sighting(1, true, "a", "style");
        var notSeen = sighting(2, false, "b", "style");

        assertThat(ProblemStates.deciding(List.of(seen, notSeen))).contains(notSeen);
    }

    @Test
    void shouldReadWhatAWorkflowLastSaidFromItsOwnSightingsAndThoseWithoutWorkflow() {
        var other = sighting(3, true, "a", "security");
        var own = sighting(1, true, "a", "style");
        var unnamed = sighting(2, false, "b", null);
        var now = new ReviewOrder(START.plusSeconds(600), START.plusSeconds(600), UUID.randomUUID());

        assertThat(ProblemStates.lastOf(List.of(other, own, unnamed), "style", now))
                .contains(unnamed);
    }

    @Test
    void shouldIgnoreSightingsThatAreNotOlderWhenReadingWhatAWorkflowLastSaid() {
        var own = sighting(1, true, "a", "style");
        var later = sighting(5, false, "b", "style");

        assertThat(ProblemStates.lastOf(List.of(own, later), "style", later.order()))
                .contains(own);
    }
}
