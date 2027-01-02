package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The facts that the gate reads about a removed person and about the work. {@link MaySpeakTest} has the rules. */
@Tag("unit")
class FeedbackGateTest {
    private static final long WORKSPACE = 1;
    private static final long DEVELOPER = 7;
    private static final long ITEM = 9;

    @Test
    void shouldStopFeedbackForARemovedPerson() {
        assertThat(reasonFor(Set.of(DEVELOPER), mock(WorkItems.class))).isEqualTo(FeedbackStopReason.PERSON_SUPPRESSED);
    }

    @Test
    void shouldStopFeedbackForAPersonWhomReviewsDoNotCover() {
        assertThat(reasonFor(Set.of(), mock(WorkItems.class), Set.of()))
                .isEqualTo(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE);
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
        return reasonFor(Set.of(), work);
    }

    private static @Nullable FeedbackStopReason reasonFor(Set<Long> removed, WorkItems work) {
        return reasonFor(removed, work, Set.of(DEVELOPER));
    }

    private static @Nullable FeedbackStopReason reasonFor(Set<Long> removed, WorkItems work, Set<Long> covered) {
        var review = new FeedbackReviews.SendFacts(
                UUID.randomUUID(), ReviewStatus.RUNNING, ReviewOrigin.REQUEST, 0, Instant.EPOCH);
        var reviews = mock(FeedbackReviews.class);
        when(reviews.sendFacts(WORKSPACE, List.of(review.reviewId()))).thenReturn(List.of(review));
        var policy = mock(FeedbackGateRepository.PolicyRow.class);
        when(policy.getDeliveryEnabled()).thenReturn(true);
        when(reviews.admitsWork(WORKSPACE, review.reviewId())).thenReturn(true);
        var people = mock(MemberReviewScope.class);
        when(people.admittedAccountIds(WORKSPACE, Set.of(DEVELOPER))).thenReturn(covered);
        var basis = mock(FeedbackGateRepository.class);
        when(basis.policy(WORKSPACE, DEVELOPER)).thenReturn(Optional.of(policy));
        var members = mock(Members.class);
        when(members.mayServe(any())).thenReturn(new ServingAnswer.Go(Set.of(DataHandlingTier.values())));
        var removals = mock(Removals.class);
        when(removals.removedAccounts(Set.of(DEVELOPER))).thenReturn(removed);
        var gate = new FeedbackGate(
                basis,
                work,
                mock(ProductItemQuery.class),
                reviews,
                people,
                removals,
                mock(RestoreHold.class),
                mock(),
                Clock.systemUTC(),
                members,
                mock());
        return gate.refusal(new FeedbackGate.Question(WORKSPACE, review.reviewId(), ITEM, "r1", DEVELOPER));
    }
}
