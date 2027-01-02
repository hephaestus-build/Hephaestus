package de.tum.cit.aet.hephaestus.reviews.findings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.ReviewOrder;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemState;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemStates.Placed;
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

    /** A finding of the review that was ordered {@code minute} minutes after the start. */
    private static Placed finding(int minute, boolean seen, String revision, @Nullable String workflow) {
        var at = START.plusSeconds(60L * minute);
        return new Placed(UUID.randomUUID(), seen, revision, workflow, new ReviewOrder(at, at, UUID.randomUUID()));
    }

    @Test
    void shouldHaveNoStateWhenNoResultSightsTheProblem() {
        assertThat(ProblemStates.of(List.of())).isEmpty();
    }

    @Test
    void shouldBeOpenWhenTheNewestFindingSawIt() {
        assertThat(ProblemStates.of(List.of(finding(1, true, "a", "style")))).contains(ProblemState.OPEN);
    }

    @Test
    void shouldBeRepairedWhenALaterRevisionNoLongerShowsIt() {
        var findings = List.of(finding(1, true, "a", "style"), finding(2, false, "b", "style"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldBeWithdrawnWhenAnotherLookAtTheSameRevisionNoLongerShowsIt() {
        var findings = List.of(finding(1, true, "a", "style"), finding(2, false, "a", "style"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.WITHDRAWN);
    }

    @Test
    void shouldBeOpenAgainWhenALaterResultSeesARepairedProblem() {
        var findings = List.of(
                finding(1, true, "a", "style"), finding(2, false, "b", "style"), finding(3, true, "c", "style"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldStayOpenWhenOnlyOneOfTwoWorkflowsNoLongerSeesIt() {
        var findings = List.of(
                finding(1, true, "a", "style"), finding(2, true, "a", "security"), finding(3, false, "b", "style"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldBeRepairedWhenEachWorkflowThatSawItNoLongerDoes() {
        var findings = List.of(
                finding(1, true, "a", "style"),
                finding(2, true, "a", "security"),
                finding(3, false, "b", "style"),
                finding(4, false, "b", "security"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldLetAnyWorkflowRepairAProblemThatAResultWithoutWorkflowSaw() {
        var findings = List.of(finding(1, true, "a", null), finding(2, false, "b", "style"));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.REPAIRED);
    }

    @Test
    void shouldBeOpenWhenAResultWithoutWorkflowSeesItAfterAWorkflowDidNot() {
        var findings =
                List.of(finding(1, true, "a", "style"), finding(2, false, "b", "style"), finding(3, true, "c", null));

        assertThat(ProblemStates.of(findings)).contains(ProblemState.OPEN);
    }

    @Test
    void shouldNameTheNewestSeenFindingAsDecidingWhileTheProblemIsOpen() {
        var older = finding(1, true, "a", "style");
        var newer = finding(2, true, "a", "security");
        var notSeen = finding(3, false, "b", "style");

        assertThat(ProblemStates.deciding(List.of(older, newer, notSeen))).contains(newer);
    }

    @Test
    void shouldNameTheNewestFindingAsDecidingWhenNoWorkflowSeesTheProblem() {
        var seen = finding(1, true, "a", "style");
        var notSeen = finding(2, false, "b", "style");

        assertThat(ProblemStates.deciding(List.of(seen, notSeen))).contains(notSeen);
    }

    @Test
    void shouldReadWhatAWorkflowLastSaidFromItsOwnFindingsAndThoseWithoutWorkflow() {
        var other = finding(3, true, "a", "security");
        var own = finding(1, true, "a", "style");
        var unnamed = finding(2, false, "b", null);
        var now = new ReviewOrder(START.plusSeconds(600), START.plusSeconds(600), UUID.randomUUID());

        assertThat(ProblemStates.lastOf(List.of(other, own, unnamed), "style", now))
                .contains(unnamed);
    }

    @Test
    void shouldIgnoreFindingsThatAreNotOlderWhenReadingWhatAWorkflowLastSaid() {
        var own = finding(1, true, "a", "style");
        var later = finding(5, false, "b", "style");

        assertThat(ProblemStates.lastOf(List.of(own, later), "style", later.order()))
                .contains(own);
    }
}
