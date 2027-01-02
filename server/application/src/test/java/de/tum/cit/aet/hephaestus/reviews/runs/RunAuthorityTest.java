package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWriteGuard;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

@Tag("unit")
class RunAuthorityTest {
    @Test
    void shouldRejectAnotherItemBeforeLoadingPracticeAssignments() {
        var tx = mock(ReviewRequestTransactions.class);
        var reviews = mock(ReviewRepository.class);
        var runs = mock(ReviewRunRepository.class);
        var targets = mock(ReviewTargetRepository.class);
        var assignments = mock(ReviewAssignmentQuery.class);
        var policy = mock(ReviewMemberAiPolicy.class);
        var members = mock(Members.class);
        var trials = mock(SavedTrialInputs.class);
        var admins = mock(StandingWorkspaceAccess.class);
        var authority = new RunAuthority(
                tx,
                reviews,
                runs,
                targets,
                assignments,
                mock(ReviewWorkflows.class),
                mock(ProductItemQuery.class),
                policy,
                members,
                mock(PracticeReviewCoverageService.class),
                mock(WorkspaceQueries.class),
                trials,
                admins,
                mock(ReviewWriteGuard.class));
        var id = UUID.randomUUID();
        var review = Review.builder()
                .workspaceId(7)
                .id(id)
                .itemId(9)
                .itemVersion("revision")
                .audience(ReviewAudience.PERSONAL)
                .kind(ReviewKind.TRIAL)
                .requestedById(13L)
                .build();
        var run = new ReviewRun(7, id, RuntimeProtocol.object(), RuntimeProtocol.object(), null, Instant.EPOCH);
        var target = new ReviewTarget(run, 5, 6, 10, null, null);
        var audience = mock(ReviewRunRepository.Audience.class);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(tx.tryShareContext(7)).thenReturn(true);
        when(runs.review(7, run.getRunId())).thenReturn(Optional.of(id));
        when(runs.audience(7, id)).thenReturn(Optional.of(audience));
        when(audience.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        when(audience.getRequestedById()).thenReturn(13L);
        when(admins.mayAdminister(7, 13)).thenReturn(true);
        when(trials.available(review)).thenReturn(true);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(reviews.lockByIdAndWorkspaceId(id, 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, id)).thenReturn(List.of(target));

        assertThatThrownBy(() -> authority.held(7, run.getRunId(), locked -> true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stale");
        verifyNoInteractions(assignments, policy);
    }

    /** The version comes before the review in the order of the locks. */
    @Test
    void shouldRunNothingAndLockNoReviewOnceItsSubmittedVersionEnded() {
        var tx = mock(ReviewRequestTransactions.class);
        var reviews = mock(ReviewRepository.class);
        var runs = mock(ReviewRunRepository.class);
        var members = mock(Members.class);
        var guard = mock(ReviewWriteGuard.class);
        var audience = mock(ReviewRunRepository.Audience.class);
        var authority = new RunAuthority(
                tx,
                reviews,
                runs,
                mock(ReviewTargetRepository.class),
                mock(ReviewAssignmentQuery.class),
                mock(ReviewWorkflows.class),
                mock(ProductItemQuery.class),
                mock(ReviewMemberAiPolicy.class),
                members,
                mock(PracticeReviewCoverageService.class),
                mock(WorkspaceQueries.class),
                mock(SavedTrialInputs.class),
                mock(StandingWorkspaceAccess.class),
                guard);
        var id = UUID.randomUUID();
        var run = UUID.randomUUID();
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(tx.tryShareContext(7)).thenReturn(true);
        when(runs.review(7, run)).thenReturn(Optional.of(id));
        when(runs.audience(7, id)).thenReturn(Optional.of(audience));
        when(audience.getAudience()).thenReturn(ReviewAudience.BOARD);
        when(audience.getRequestedById()).thenReturn(13L);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(guard.holdsEndedVersion(7, id)).thenReturn(true);

        assertThatThrownBy(() -> authority.held(7, run, locked -> fail("a result of an ended version")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("gone");
        verify(reviews, never()).lockByIdAndWorkspaceId(any(), anyLong());
    }

    /** What can forbid a result after its run started. */
    enum Change {
        NOTHING,
        /** A trial whose requester may still read its work. */
        NOTHING_OF_A_TRIAL,
        /** Among others, the channel of the thread is paused. Then no model call and no answer passes. */
        WORK_OF_A_TRIAL_UNAVAILABLE,
        SHARED_WORK_OFF,
        REQUESTER_LEFT,
        AI_REFUSED,
        /** The Review has no Workflow with the key of the run. */
        WORKFLOW_GONE,
        WORKSPACE_INACTIVE,
        WORK_OUT_OF_SCOPE,
        PERSON_NOT_ELIGIBLE,
        PERSON_OUT_OF_SCOPE,
        /** Hidden after the start: the run goes on and stores nothing about the person. */
        PERSON_NOT_ELIGIBLE_AFTER_THE_START,
        /** The other person of the run may still be reviewed. */
        ONE_OF_TWO_NOT_ELIGIBLE
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldRefuseARunWhoseWorkOrPeopleMayNoLongerBeReviewed(Change change) {
        var tx = mock(ReviewRequestTransactions.class);
        var reviews = mock(ReviewRepository.class);
        var runs = mock(ReviewRunRepository.class);
        var targets = mock(ReviewTargetRepository.class);
        var assignments = mock(ReviewAssignmentQuery.class);
        var workflows = mock(ReviewWorkflows.class);
        var policy = mock(ReviewMemberAiPolicy.class);
        var members = mock(Members.class);
        var coverage = mock(PracticeReviewCoverageService.class);
        var workspaces = mock(WorkspaceQueries.class);
        var trials = mock(SavedTrialInputs.class);
        var admins = mock(StandingWorkspaceAccess.class);
        var authority = new RunAuthority(
                tx,
                reviews,
                runs,
                targets,
                assignments,
                workflows,
                mock(ProductItemQuery.class),
                policy,
                members,
                coverage,
                workspaces,
                trials,
                admins,
                mock(ReviewWriteGuard.class));
        boolean trial = EnumSet.of(Change.NOTHING_OF_A_TRIAL, Change.WORK_OF_A_TRIAL_UNAVAILABLE)
                .contains(change);
        var id = UUID.randomUUID();
        var review = Review.builder()
                .workspaceId(7)
                .id(id)
                .itemId(9)
                .itemVersion("revision")
                .audience(ReviewAudience.PERSONAL)
                .kind(trial ? ReviewKind.TRIAL : ReviewKind.ITEM)
                .checks(RuntimeProtocol.object().put("trialWorkflowVersion", 10))
                .requestedById(trial ? 13L : null)
                .build();
        when(admins.mayAdminister(7, 13)).thenReturn(true);
        when(trials.available(review)).thenReturn(change == Change.NOTHING_OF_A_TRIAL);
        var run = new ReviewRun(
                7,
                id,
                RuntimeProtocol.object().put("workflow", "code").put("id", "10"),
                RuntimeProtocol.object(),
                null,
                Instant.EPOCH);
        if (change != Change.WORKFLOW_GONE)
            when(workflows.method(7, id, "code")).thenReturn(new ReviewMethod(1, "digest", List.of()));
        if (change == Change.PERSON_NOT_ELIGIBLE_AFTER_THE_START) review.start(Instant.EPOCH);
        var people = change == Change.ONE_OF_TWO_NOT_ELIGIBLE ? List.of(13L, 15L) : List.of(13L);
        var audience = mock(ReviewRunRepository.Audience.class);
        var practice = mock(PinnedPractice.class);
        var workspace = mock(ReviewWorkspace.class);
        var scope = new WorkspaceReviewScope(
                ReviewScopeMode.ALL,
                ReviewScopeMode.SELECTED,
                List.of(),
                change == Change.PERSON_OUT_OF_SCOPE ? List.of() : people);
        when(tx.writeOfWorkspace(eq(7L), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
        when(tx.tryShareContext(7)).thenReturn(true);
        when(runs.review(7, run.getRunId())).thenReturn(Optional.of(id));
        when(runs.audience(7, id)).thenReturn(Optional.of(audience));
        when(runs.people(7, id)).thenReturn(Set.copyOf(people));
        when(audience.getAudience()).thenReturn(ReviewAudience.PERSONAL);
        when(audience.getRequestedById()).thenReturn(trial ? 13L : null);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(reviews.lockByIdAndWorkspaceId(id, 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, id))
                .thenReturn(people.stream()
                        .map(person -> new ReviewTarget(run, 5, 6, 9, person, "AUTHOR"))
                        .toList());
        when(practice.practiceVersionId()).thenReturn(6L);
        when(practice.questions())
                .thenReturn(new PinnedPractice.Questions(10, AboutRole.AUTHOR, "What?", "", List.of()));
        when(assignments.findForItem(7, id, 9, List.of(5L)))
                .thenReturn(Map.of(
                        5L,
                        new ReviewAssignmentSnapshot(
                                new ReviewAssignmentId(id, 5, 9),
                                mock(ItemRef.class),
                                new ItemVersion("revision", null),
                                people,
                                "practice",
                                practice)));
        when(policy.permitsSharedWork(7, id)).thenReturn(change != Change.SHARED_WORK_OFF);
        when(policy.requesterLeft(7, id)).thenReturn(change == Change.REQUESTER_LEFT);
        when(policy.permitsAi(eq(7L), eq(id), any())).thenReturn(change != Change.AI_REFUSED);
        when(policy.modelsOfRequester(7, id)).thenReturn(Set.of(DataHandlingTier.IN_HOUSE));
        when(workspaces.findById(7)).thenReturn(Optional.of(workspace));
        when(workspace.active()).thenReturn(change != Change.WORKSPACE_INACTIVE);
        when(coverage.admission(workspace))
                .thenReturn(new PracticeReviewCoverageService.Admission(
                        switch (change) {
                            case PERSON_NOT_ELIGIBLE, PERSON_NOT_ELIGIBLE_AFTER_THE_START -> Set.of();
                            case ONE_OF_TWO_NOT_ELIGIBLE -> Set.of(15L);
                            default -> Set.of(13L);
                        },
                        scope));
        when(coverage.admitsWork(7, scope, 9)).thenReturn(change != Change.WORK_OUT_OF_SCOPE);

        if (EnumSet.of(
                        Change.NOTHING,
                        Change.NOTHING_OF_A_TRIAL,
                        Change.PERSON_NOT_ELIGIBLE_AFTER_THE_START,
                        Change.ONE_OF_TWO_NOT_ELIGIBLE)
                .contains(change)) {
            boolean withheld = authority.held(
                    7, run.getRunId(), locked -> locked.withheld().test(13L));
            assertThat(withheld)
                    .isEqualTo(!EnumSet.of(Change.NOTHING, Change.NOTHING_OF_A_TRIAL)
                            .contains(change));
            verify(members).mayServeHeld(argThat(work -> work.use() == ServingUse.STARTED_REVIEW));
            return;
        }
        assertThatThrownBy(() -> authority.held(7, run.getRunId(), locked -> true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(change == Change.WORKFLOW_GONE ? "gone" : "denied");
    }
}
