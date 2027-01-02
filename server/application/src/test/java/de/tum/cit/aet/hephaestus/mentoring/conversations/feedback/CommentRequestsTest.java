package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews.CommentedReview;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews.CommentedReview.Did;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/** What becomes of a comment that asked for a review: news of the work, and the shared session answers. */
class CommentRequestsTest extends BaseUnitTest {
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final RefusedRequests refused = mock(RefusedRequests.class);
    private final ItemOrigins origins = mock(ItemOrigins.class);
    private final ItemOrigins.References words = mock(ItemOrigins.References.class);
    private final CommentRequests requests =
            new CommentRequests(reviews, plans, refused, sends, origins, words, mock(OwnerScope.class));
    private final UUID review = UUID.randomUUID();

    CommentRequestsTest() {
        lenient().when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("github.pull_request", "GITLAB"));
        lenient()
                .when(words.name("GITLAB", "github.pull_request"))
                .thenReturn(new ItemOrigins.Name("merge request", "merge requests"));
    }

    @ParameterizedTest
    @EnumSource(Did.class)
    void shouldTellTheWorkSessionThatACommentWaits(Did did) {
        ended(did);
        when(sends.unanswered(11L, 22L, "abc")).thenReturn(true);

        requests.on(new CommentRequest.Ended(11L, review));

        verify(plans).asked(eq(11L), eq(22L), eq("asked:GITLAB:44"), eq("abc"), contains("has no answer"));
    }

    @Test
    void shouldTellNothingWhenTheWorkSessionAnsweredTheCommentAlready() {
        ended(Did.REVIEWED);

        requests.on(new CommentRequest.Ended(11L, review));

        verify(plans, never()).asked(anyLong(), anyLong(), any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(NotStarted.class)
    void shouldKeepWhyNoReviewStartedInTheWordsOfTheTool(NotStarted reason) {
        requests.on(new CommentRequest.NotReviewed(11L, 22L, command(IntegrationKind.GITLAB), reason));

        assertThat(kept("asked:GITLAB:44")).endsWith(".").doesNotContain("pull request", "GitHub");
    }

    @Test
    void shouldNameNobodysChoiceWhenAiIsNotAvailable() {
        requests.on(
                new CommentRequest.NotReviewed(11L, 22L, command(IntegrationKind.GITLAB), NotStarted.AI_UNAVAILABLE));

        assertThat(kept("asked:GITLAB:44")).isEqualTo("an AI review is not available for this merge request now.");
    }

    /** Any tool can carry the answer, so the words come from its declaration. */
    @Test
    void shouldUseTheWordsOfTheToolThatCarriesTheAnswer() {
        var tool = new IntegrationKind("DRAW", IntegrationFamily.SCM, "Draw");
        when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("draw.sheet", "DRAW"));
        when(words.name("DRAW", "draw.sheet")).thenReturn(new ItemOrigins.Name("sheet", "sheets"));

        requests.on(new CommentRequest.NotReviewed(11L, 22L, command(tool), NotStarted.NOT_ALLOWED));

        assertThat(kept("asked:DRAW:44"))
                .isEqualTo("only the author or an assignee of this sheet, or a"
                        + " workspace admin, can ask for a review, and only from a Draw account that is linked to their"
                        + " Hephaestus account.");
    }

    /** The only effect is the fact, so nothing here can write in the name of the session. */
    private String kept(String id) {
        var why = ArgumentCaptor.forClass(String.class);
        verify(refused).refused(eq(11L), eq(22L), eq(id), eq("abc"), why.capture());
        verifyNoMoreInteractions(refused);
        verifyNoInteractions(plans, sends);
        return why.getValue();
    }

    private void ended(Did did) {
        when(reviews.endedForComment(11L, review))
                .thenReturn(Optional.of(new CommentedReview(22L, command(IntegrationKind.GITLAB), did)));
    }

    private static ReviewRequest.CommentAnswer command(IntegrationKind kind) {
        return new ReviewRequest.CommentAnswer(kind, 44L, "abc");
    }
}
