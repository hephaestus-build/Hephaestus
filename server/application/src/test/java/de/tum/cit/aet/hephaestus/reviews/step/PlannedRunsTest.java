package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PlannedRunsTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final UUID REVIEW = UUID.randomUUID();
    private static final WorkflowInvocation FIRST = new WorkflowInvocation(50, List.of(1L, 2L));
    private static final WorkflowInvocation SECOND = new WorkflowInvocation(60, List.of(3L));
    private static final String HAND_OFF = ReviewStepPath.root("hand-off", FIRST.identity());
    private static final String TESTS = ReviewStepPath.root("tests", SECOND.identity());

    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final PracticeWorkflows workflows = mock(PracticeWorkflows.class);
    private final PlannedRuns planned = new PlannedRuns(reviews, workflows);

    @BeforeEach
    void practices() {
        when(workflows.pinned(WORKSPACE, Set.of(101L, 102L, 103L)))
                .thenReturn(Map.of(
                        101L, pinned(50, "hand-off", "a", "read-issue", "check", "child"),
                        102L, pinned(50, "hand-off", "a", "read-issue", "check", "child"),
                        103L, pinned(60, "tests", "b", "run-tests")));
    }

    @ParameterizedTest
    @CsvSource({
        "HAND_OFF, WORKFLOW, a, true",
        "TESTS, WORKFLOW, b, true",
        "HAND_OFF/check, AGENT, a, true",
        "HAND_OFF/check/read-issue, READ, a, false",
        "HAND_OFF/child, WORKFLOW, a, true",
        "HAND_OFF/child/read-issue, READ, a, true",
        "HAND_OFF/child/read-issue, AGENT, a, false",
        "HAND_OFF/child/check, CODE, a, false",
        "HAND_OFF/child, READ, a, false",
        "TESTS/run-tests, CODE, b, true",
        // The outermost step is the run, and only it is.
        "HAND_OFF, READ, a, false",
        "HAND_OFF/check, WORKFLOW, a, false",
        "check, AGENT, a, false",
        "hand-off, WORKFLOW, a, false",
        // Another package, or a package that is not the stored one.
        "HAND_OFF, WORKFLOW, b, false",
        "HAND_OFF/check, AGENT, b, false",
        "TESTS/check, AGENT, b, false",
        // A name that no manifest lists, at each depth.
        "HAND_OFF/a-word, READ, a, false",
        "HAND_OFF/a-word/check, AGENT, a, false",
        "HAND_OFF/check/a-word, READ, a, false"
    })
    void shouldHaveOnlyTheStepsOfItsPackages(String path, ReviewStepKind kind, String digest, boolean expected) {
        runs(FIRST, SECOND);
        assertThat(have(path.replace("HAND_OFF", HAND_OFF).replace("TESTS", TESTS), kind, digest))
                .isEqualTo(expected);
    }

    @Test
    void shouldHaveNoStepWhenTheReviewStoredNoSuchRun() {
        runs(new WorkflowInvocation(50, List.of(2L)));
        assertThat(have(HAND_OFF, ReviewStepKind.WORKFLOW, "a"))
                .as("the run of other practices")
                .isFalse();

        runs(new WorkflowInvocation(60, FIRST.practiceIds()));
        assertThat(have(
                        ReviewStepPath.root("hand-off", new WorkflowInvocation(60, FIRST.practiceIds()).identity()),
                        ReviewStepKind.WORKFLOW,
                        "a"))
                .as("the practice names another package than the run")
                .isFalse();

        runs();
        assertThat(have(HAND_OFF, ReviewStepKind.WORKFLOW, "a"))
                .as("a review without a package")
                .isFalse();
        when(reviews.find(WORKSPACE, REVIEW)).thenReturn(Optional.empty());
        assertThat(have(HAND_OFF, ReviewStepKind.WORKFLOW, "a"))
                .as("no such review")
                .isFalse();
    }

    private boolean have(String path, ReviewStepKind kind, String digest) {
        return planned.have(
                WORKSPACE,
                REVIEW,
                new ReviewSteps.Begin(ReviewStepPath.parse(path).orElseThrow(), kind, digest, "d".repeat(64), null));
    }

    private void runs(WorkflowInvocation... runs) {
        var review = mock(ReviewSnapshot.class);
        when(review.invocations()).thenReturn(List.of(runs));
        if (runs.length > 0) {
            var practices = List.of(practice(1), practice(2), practice(3));
            when(review.practices()).thenReturn(practices);
        }
        when(reviews.find(WORKSPACE, REVIEW)).thenReturn(Optional.of(review));
    }

    private static PinnedPractice practice(long id) {
        var practice = mock(PinnedPractice.class);
        when(practice.practiceId()).thenReturn(id);
        when(practice.practiceVersionId()).thenReturn(100 + id);
        return practice;
    }

    private static PinnedWorkflow pinned(long id, String key, String digest, String... steps) {
        return new PinnedWorkflow(
                "names-goal",
                new PinnedWorkflow.Workflow(
                        id,
                        key,
                        1,
                        key,
                        digest,
                        true,
                        List.of(steps).stream()
                                .map(name -> new PinnedWorkflow.Step(
                                        name,
                                        name,
                                        switch (name) {
                                            case "child" -> "WORKFLOW";
                                            case "run-tests" -> "CODE";
                                            case "read-issue" -> "READ";
                                            default -> "AGENT";
                                        }))
                                .toList(),
                        Map.of()));
    }
}
