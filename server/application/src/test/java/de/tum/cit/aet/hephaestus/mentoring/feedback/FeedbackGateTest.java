package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFreshness;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The facts that the gate reads about a removed person and about the work. {@link MaySpeakTest} has the rules. */
@Tag("unit")
class FeedbackGateTest {
    private static final long WORKSPACE = 1;
    private static final long DEVELOPER = 7;
    private static final long ITEM = 9;

    @ParameterizedTest
    @EnumSource(FeedbackDestination.class)
    void shouldStopFeedbackForARemovedPersonAtEveryDestination(FeedbackDestination destination) {
        var admitted = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));

        assertThat(reasonFor(admitted, destination, Set.of(DEVELOPER))).isEqualTo(FeedbackStopReason.PERSON_SUPPRESSED);
    }

    /** No source reads the work here, so work that is still there stops as not visible. */
    @Test
    void shouldStopFeedbackOnWorkThatIsRemovedOrUnknownInTheWorkspace() {
        assertThat(reasonOnWork(new WorkItems.Stored(ITEM, "github.pull_request", null, null, null, null)))
                .isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
        assertThat(reasonOnWork(new WorkItems.Stored(ITEM, "github.pull_request", Instant.EPOCH, null, null, null)))
                .isEqualTo(FeedbackStopReason.ITEM_GONE);
        assertThat(reasonOnWork()).isEqualTo(FeedbackStopReason.ITEM_GONE);
    }

    private static @Nullable FeedbackStopReason reasonOnWork(WorkItems.Stored... rows) {
        var work = mock(WorkItems.class);
        when(work.items(WORKSPACE, Set.of(ITEM))).thenReturn(List.of(rows));
        var admitted = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));
        return reasonFor(admitted, FeedbackDestination.ON_WORK, Set.of(), work);
    }

    private static @Nullable FeedbackStopReason reasonFor(
            ServingAnswer answer, FeedbackDestination destination, Set<Long> removed) {
        return reasonFor(answer, destination, removed, mock(WorkItems.class));
    }

    private static @Nullable FeedbackStopReason reasonFor(
            ServingAnswer answer,
            FeedbackDestination destination,
            Set<Long> removed,
            WorkItems work) {
        var review = new FeedbackReviews.SendFacts(
                UUID.randomUUID(), ReviewStatus.RUNNING, ReviewOrigin.REQUEST, 0, Instant.EPOCH);
        var reviews = mock(FeedbackReviews.class);
        when(reviews.sendFacts(WORKSPACE, List.of(review.reviewId()))).thenReturn(List.of(review));
        var policy = mock(FeedbackBasisRepository.PolicyRow.class);
        when(policy.getRepositoryScope()).thenReturn(ReviewScopeMode.ALL);
        when(policy.getPeopleScope()).thenReturn(ReviewScopeMode.ALL);
        when(policy.getDeliveryEnabled()).thenReturn(true);
        var basis = mock(FeedbackBasisRepository.class);
        when(basis.policy(WORKSPACE, DEVELOPER)).thenReturn(Optional.of(policy));
        var members = mock(Members.class);
        when(members.mayServe(any()))
                .thenAnswer(call -> call.<Members.Work>getArgument(0).audience() instanceof Members.Nobody
                        ? new ServingAnswer.Go(Set.of(DataHandlingTier.values()))
                        : answer);
        var removals = mock(Removals.class);
        when(removals.removedAccounts(Set.of(DEVELOPER))).thenReturn(removed);
        var gate = new FeedbackGate(
                basis,
                work,
                mock(FeedbackCopyRepository.class),
                mock(CheckRepository.class),
                mock(Practices.class),
                mock(FeedbackPractices.class),
                mock(CheckFreshness.class),
                reviews,
                mock(StoppedPractices.class),
                mock(FeedbackModeQuery.class),
                mock(EvidenceAuthorization.class),
                removals,
                mock(SilentModeQuery.class),
                List.of(),
                Clock.systemUTC(),
                members,
                mock());
        var item = new ItemRef(WORKSPACE, ITEM, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), null);
        var snapshot = new ReviewSnapshot(review.reviewId(), WORKSPACE, item, ReviewKind.ITEM,
                null, ReviewOrigin.REQUEST, 0, List.of());
        return gate.evaluateComposition(snapshot, DEVELOPER, List.of(), destination).reason();
    }
}
