package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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
        var authority = new RunAuthority(
                tx,
                reviews,
                runs,
                targets,
                assignments,
                policy,
                members,
                mock(PracticeReviewCoverageService.class),
                mock(WorkspaceQueries.class),
                mock(SavedTrialInputs.class),
                mock(StandingWorkspaceAccess.class));
        var id = UUID.randomUUID();
        var review = Review.builder()
                .workspaceId(7)
                .id(id)
                .itemId(9)
                .itemVersion("revision")
                .audience(ReviewAudience.PERSONAL)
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
        when(audience.getRequestedById()).thenReturn(null);
        when(members.mayServeHeld(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE)));
        when(reviews.lockByIdAndWorkspaceId(id, 7)).thenReturn(Optional.of(review));
        when(runs.findByWorkspaceIdAndRunId(7, run.getRunId())).thenReturn(Optional.of(run));
        when(targets.findByWorkspaceIdAndReviewIdOrderById(7, id)).thenReturn(List.of(target));

        assertThatThrownBy(() -> authority.held(7, run.getRunId(), locked -> true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("stale");
        verifyNoInteractions(assignments, policy);
    }
}
