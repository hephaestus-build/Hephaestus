package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews.CommentedReview;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews.CommentedReview.Did;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/** What becomes of a comment that asked for a review: news of the work, and the work session answers. */
class CommentRequestsTest extends BaseUnitTest {
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final ItemSends sends = mock(ItemSends.class);
    private final OnWork work = mock(OnWork.class);
    private final ItemOrigins origins = mock(ItemOrigins.class);
    private final ItemOrigins.References words = mock(ItemOrigins.References.class);
    private final CommentRequests requests =
            new CommentRequests(reviews, plans, sends, work, origins, words, mock(OwnerScope.class));
    private final UUID review = UUID.randomUUID();

    CommentRequestsTest() {
        lenient().when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("scm.pull_request", "GITLAB"));
        lenient()
                .when(words.name("GITLAB", "scm.pull_request"))
                .thenReturn(new ItemOrigins.Name("merge request", "merge requests"));
        lenient()
                .when(plans.asked(eq(11L), eq(22L), any(), any(), any(), anyBoolean()))
                .thenReturn(7L);
        lenient()
                .when(work.say(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new Answer.Refused<>(Answer.Reason.STALE, 7L, List.of()));
    }

    @ParameterizedTest
    @EnumSource(Did.class)
    void shouldTellTheWorkSessionThatACommentWaitsAndSendNothing(Did did) {
        ended(did);
        when(sends.unanswered(11L, 22L, "44")).thenReturn(true);

        requests.on(new CommentRequest.Ended(11L, review));

        verify(plans).asked(eq(11L), eq(22L), eq("asked:GITLAB:44"), eq("44"), contains("has no answer"), eq(false));
        verifyNoInteractions(work);
    }

    @Test
    void shouldTellNothingWhenTheWorkSessionAnsweredTheCommentAlready() {
        ended(Did.REVIEWED);

        requests.on(new CommentRequest.Ended(11L, review));

        verify(plans, never()).asked(anyLong(), anyLong(), any(), any(), any(), anyBoolean());
        verifyNoInteractions(work);
    }

    @ParameterizedTest
    @EnumSource(NotStarted.class)
    void shouldAnswerInTheNameOfTheWorkSessionWhyNoReviewStarted(NotStarted reason) {
        requests.on(new CommentRequest.NotReviewed(11L, 22L, command(IntegrationKind.GITLAB), reason));

        assertThat(said("asked:GITLAB:44"))
                .startsWith("Hephaestus did not start a review: ")
                .endsWith(".")
                .doesNotContain("pull request", "GitHub");
    }

    @Test
    void shouldNameNobodysChoiceWhenAiIsNotAvailable() {
        requests.on(
                new CommentRequest.NotReviewed(11L, 22L, command(IntegrationKind.GITLAB), NotStarted.AI_UNAVAILABLE));

        assertThat(said("asked:GITLAB:44"))
                .isEqualTo("Hephaestus did not start a review: an AI review is not available for this merge request"
                        + " now.");
    }

    /** Any tool can carry the answer, so the words come from its declaration. */
    @Test
    void shouldUseTheWordsOfTheToolThatCarriesTheAnswer() {
        var tool = new IntegrationKind("DRAW", IntegrationFamily.SCM, "Draw");
        when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("draw.sheet", "DRAW"));
        when(words.name("DRAW", "draw.sheet")).thenReturn(new ItemOrigins.Name("sheet", "sheets"));

        requests.on(new CommentRequest.NotReviewed(11L, 22L, command(tool), NotStarted.NOT_ALLOWED));

        assertThat(said("asked:DRAW:44"))
                .isEqualTo("Hephaestus did not start a review: only the author or an assignee of this sheet, or a"
                        + " workspace admin, can ask for a review, and only from a Draw account that is linked to their"
                        + " Hephaestus account.");
    }

    @Test
    void shouldKeepInThePlanWhyNoAnswerCouldBeSent() {
        when(work.say(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new Answer.Refused<>(
                        Answer.Reason.NOT_ALLOWED, 7L, List.of(), "Hephaestus cannot read the work now"));

        requests.on(
                new CommentRequest.NotReviewed(11L, 22L, command(IntegrationKind.GITLAB), NotStarted.WORK_UNREADABLE));

        verify(plans).unanswered(11L, 22L, "asked:GITLAB:44", "44", "Hephaestus cannot read the work now");
    }

    private String said(String key) {
        var send = ArgumentCaptor.forClass(ItemSends.Send.class);
        var action = ArgumentCaptor.forClass(String.class);
        verify(work).say(eq(11L), eq(22L), send.capture(), action.capture(), any());
        String text = send.getValue().text();
        assertThat(action.getValue()).isEqualTo("COMMENT");
        assertThat(send.getValue())
                .isEqualTo(new ItemSends.Send(
                        key,
                        "work:22",
                        Intent.Kind.TELL,
                        List.of(),
                        List.of("thread:44"),
                        7L,
                        text,
                        List.of(),
                        Map.of()));
        return text;
    }

    private void ended(Did did) {
        when(reviews.endedForComment(11L, review))
                .thenReturn(Optional.of(new CommentedReview(22L, command(IntegrationKind.GITLAB), did)));
    }

    private static ReviewRequest.CommentAnswer command(IntegrationKind kind) {
        return new ReviewRequest.CommentAnswer(kind, 44L, null);
    }
}
