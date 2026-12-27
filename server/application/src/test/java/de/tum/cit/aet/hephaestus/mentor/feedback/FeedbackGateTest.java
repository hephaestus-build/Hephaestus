package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** What a person's AI choice and their removal do to feedback, for each place that shows it. */
@Tag("unit")
class FeedbackGateTest {
    private static final long WORKSPACE = 1;
    private static final long DEVELOPER = 7;
    private static final long ITEM = 9;

    /** The feedback here has no evidence, so feedback that no choice stops is stopped for that. */
    @ParameterizedTest
    @CsvSource({
        "CHOOSE_FIRST, ON_WORK, NO_AI",
        "CHOOSE_FIRST, PRACTICE_PAGE, EVIDENCE_NOT_PERMITTED",
        "CHOOSE_FIRST, CONVERSATION, EVIDENCE_NOT_PERMITTED",
        "NO_AI, ON_WORK, NO_AI",
        "NO_AI, PRACTICE_PAGE, NO_AI",
        "NO_AI, CONVERSATION, NO_AI"
    })
    void shouldKeepWhatOnlyTheDeveloperSeesWhenTheyHaveMadeNoChoice(
            ServingAnswer.PrivateReason reason, FeedbackDestination destination, FeedbackStopReason expected) {
        assertThat(reasonFor(new ServingAnswer.PrivateEnd(reason, Set.of(DEVELOPER)), destination, Set.of()))
                .isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(FeedbackDestination.class)
    void shouldStopFeedbackForARemovedPersonAtEveryDestination(FeedbackDestination destination) {
        var admitted = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));

        assertThat(reasonFor(admitted, destination, Set.of(DEVELOPER))).isEqualTo(FeedbackStopReason.PERSON_SUPPRESSED);
    }

    /** No source reads the work here, so work that is still there stops as not visible. */
    @Test
    void shouldStopFeedbackOnWorkThatIsRemovedOrUnknownInTheWorkspace() {
        assertThat(reasonOnWork(new WorkItems.Stored(ITEM, "scm.pull_request", 3L, null, null, null)))
                .isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
        assertThat(reasonOnWork(new WorkItems.Stored(ITEM, "scm.pull_request", 3L, null, null, Instant.EPOCH)))
                .isEqualTo(FeedbackStopReason.ITEM_GONE);
        assertThat(reasonOnWork()).isEqualTo(FeedbackStopReason.ITEM_GONE);
    }

    private static @Nullable FeedbackStopReason reasonOnWork(WorkItems.Stored... rows) {
        var work = mock(WorkItems.class);
        when(work.items(WORKSPACE, Set.of(ITEM))).thenReturn(List.of(rows));
        var admitted = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));
        return reasonFor(admitted, FeedbackDestination.ON_WORK, Set.of(), ITEM, work);
    }

    private static @Nullable FeedbackStopReason reasonFor(
            ServingAnswer answer, FeedbackDestination destination, Set<Long> removed) {
        return reasonFor(answer, destination, removed, null, mock(WorkItems.class));
    }

    private static @Nullable FeedbackStopReason reasonFor(
            ServingAnswer answer,
            FeedbackDestination destination,
            Set<Long> removed,
            @Nullable Long itemId,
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
                mock(ResultRepository.class),
                mock(Practices.class),
                mock(ResultFreshness.class),
                reviews,
                mock(StoppedPractices.class),
                mock(FeedbackModeQuery.class),
                mock(EvidenceAuthorization.class),
                removals,
                mock(SilentModeQuery.class),
                List.of(),
                Clock.systemUTC(),
                members);
        var feedback = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .reviewId(review.reviewId())
                .developerId(DEVELOPER)
                .destination(destination)
                .itemId(itemId)
                .build();

        return gate.evaluate(feedback, FeedbackCheckStage.EGRESS).reason();
    }
}
