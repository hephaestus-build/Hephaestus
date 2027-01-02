package de.tum.cit.aet.hephaestus.reviews.runs.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiPreferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.BoardReviewRequesters;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReviewMemberAiPolicyTest extends BaseUnitTest {
    private static final long REQUESTER = 9L;

    @Test
    void shouldUseTheFrozenDeveloperInsteadOfTheRequester() {
        var preferences = mock(MemberAiPreferences.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var people = List.of(5L);
        when(preferences.forDeveloper(5L)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                removals,
                sources,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));
        assertThat(policy.permitsAi(1L, RuntimeReviewTestData.REVIEW, people)).isTrue();
        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, people, RuntimeReviewTestData.ITEM))
                .isNull();
        when(removals.removedAccounts(Set.of(5L))).thenReturn(Set.of(5L));
        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, people, RuntimeReviewTestData.ITEM))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    /**
     * The claim records why it cancels: a restricted person's source is an erasure. A source of a kind that no owner
     * attributes is not, because nothing was erased.
     */
    @Test
    void shouldNameTheCauseOfASuppressedSourceForTheClaim() {
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isNull();
        when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
        when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEqualTo(ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN);
    }

    /** The work of a restricted person whose source nobody attributes: the erasure is the stronger cause. */
    @Test
    void shouldNameTheErasureWhenTheSourceIsAlsoUnattributed() {
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        // Lenient, because the policy asks about the people first and then reads no source.
        lenient().when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        when(removals.removedAccounts(Set.of(5L))).thenReturn(Set.of(5L));
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                removals,
                sources,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.suppressed(1L, RuntimeReviewTestData.REVIEW, List.of(5L), RuntimeReviewTestData.ITEM))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    @Test
    void shouldBindNoModelForWorkWhoseSourceIsSuppressed() {
        var routing = mock(RunModelRoutes.class);
        var removals = mock(Removals.class);
        var sources = noSourceSuppression();
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(MemberAiPreferences.class),
                removals,
                sources,
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.ATTRIBUTION_UNKNOWN);
        assertThat(policy.route(1, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEmpty();
        when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.PERSON_RESTRICTED);
        assertThat(policy.route(1, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEmpty();
        verifyNoInteractions(routing);
    }

    @Test
    void shouldBindNoModelForBoardWorkThatTheBoardSwitchRefuses() {
        var routing = mock(RunModelRoutes.class);
        var policy = new ReviewMemberAiPolicy(
                routing,
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                (workspaceId, reviewId) -> false,
                mock(BoardReviewRequesters.class));

        assertThat(policy.route(1, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEmpty();
        verifyNoInteractions(routing);
    }

    /**
     * P2 row 10: in a workspace with board reviews on, a member who declined AI does not stop board work. A board
     * names no developer, so no member choice is read for it. The same member's choice still refuses a review of their
     * own work.
     */
    @Test
    void shouldLetAMembersNoAiStopTheirOwnWorkButNotBoardWork() {
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(anyLong())).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        var review = RuntimeReviewTestData.REVIEW;
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                mock(Removals.class),
                noSourceSuppression(),
                (workspaceId, reviewId) -> true,
                mock(BoardReviewRequesters.class));

        assertThat(policy.permitsAi(1L, review, List.of())).isTrue();
        assertThat(policy.permitsAi(1L, review, List.of(5L))).isFalse();
    }

    @Test
    void shouldNameABoardSwitchThatCannotBeRead() {
        var policy = new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                mock(MemberAiPreferences.class),
                mock(Removals.class),
                noSourceSuppression(),
                (workspaceId, reviewId) -> {
                    throw new IllegalStateException("read failed");
                },
                mock(BoardReviewRequesters.class));

        assertThatThrownBy(() -> policy.permitsSharedWork(1L, RuntimeReviewTestData.REVIEW))
                .isInstanceOf(ReviewMemberAiPolicy.BoardSwitchUnreadable.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    /** A private review: its results name nobody, and its requester's own choice decides. */
    @Test
    void shouldObeyTheRequestersChoiceInAPrivateReviewWhoseResultsNameNobody() {
        var preferences = mock(MemberAiPreferences.class);
        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.IN_HOUSE_ONLY));
        var policy = privateReview(preferences, mock(Removals.class), true);

        assertThat(policy.modelsOfRequester(1L, RuntimeReviewTestData.REVIEW))
                .containsExactly(DataHandlingTier.IN_HOUSE);
        assertThat(policy.permitsAi(1L, RuntimeReviewTestData.REVIEW, List.of()))
                .isTrue();

        when(preferences.forDeveloper(REQUESTER)).thenReturn(new MemberAiPreferences.Decision(AiChoice.NO_AI));
        assertThat(policy.modelsOfRequester(1L, RuntimeReviewTestData.REVIEW)).isEmpty();
        assertThat(policy.permitsAi(1L, RuntimeReviewTestData.REVIEW, List.of()))
                .isFalse();
    }

    @Test
    void shouldStopAPrivateReviewWhoseRequesterLeftOrIsUnderErasure() {
        var preferences = mock(MemberAiPreferences.class);
        lenient()
                .when(preferences.forDeveloper(REQUESTER))
                .thenReturn(new MemberAiPreferences.Decision(AiChoice.CLOUD));
        var removals = mock(Removals.class);
        var member = privateReview(preferences, removals, true);
        var left = privateReview(preferences, removals, false);

        assertThat(member.permitsAi(1L, RuntimeReviewTestData.REVIEW, List.of()))
                .isTrue();
        assertThat(member.requesterLeft(1L, RuntimeReviewTestData.REVIEW)).isFalse();
        assertThat(left.permitsAi(1L, RuntimeReviewTestData.REVIEW, List.of())).isFalse();
        assertThat(left.requesterLeft(1L, RuntimeReviewTestData.REVIEW)).isTrue();

        // Lenient, because the policy also asks about the developers of the work, and this work has none.
        lenient().when(removals.removedAccounts(Set.of(REQUESTER))).thenReturn(Set.of(REQUESTER));
        assertThat(member.permitsAi(1L, RuntimeReviewTestData.REVIEW, List.of()))
                .isFalse();
        assertThat(member.suppressed(1L, RuntimeReviewTestData.REVIEW, List.of(), RuntimeReviewTestData.ITEM))
                .isEqualTo(ReviewJobCancellationReason.PERSON_DATA_ERASED);
    }

    private static ReviewMemberAiPolicy privateReview(
            MemberAiPreferences preferences, Removals removals, boolean current) {
        var requesters = mock(BoardReviewRequesters.class);
        lenient()
                .when(requesters.requesterOf(anyLong(), any()))
                .thenReturn(Optional.of(new BoardReviewRequesters.Requester(REQUESTER, current)));
        return new ReviewMemberAiPolicy(
                mock(RunModelRoutes.class),
                preferences,
                removals,
                noSourceSuppression(),
                (workspaceId, reviewId) -> true,
                requesters);
    }

    /** The source question, answered with no suppression until a test says so. */
    private static SourceSuppressions noSourceSuppression() {
        var sources = mock(SourceSuppressions.class);
        lenient().when(sources.cause(RuntimeReviewTestData.ITEM)).thenReturn(SourceSuppression.NONE);
        return sources;
    }
}
