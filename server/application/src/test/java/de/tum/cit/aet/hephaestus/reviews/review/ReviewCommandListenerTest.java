package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalMatchers.and;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.spi.ReviewCommandReplies;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFeedbackCounts.OnWork;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** A person who asks for a review by a comment always gets an answer on the work. */
class ReviewCommandListenerTest extends BaseUnitTest {
    private static final String ADDRESS = "gid://gitlab/MergeRequest/7 gid://gitlab/Discussion/abc";

    private final ReviewRequestService requests = mock(ReviewRequestService.class);
    private final ReviewCommandReplies sink = mock(ReviewCommandReplies.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewItemRepository memberships = mock(ReviewItemRepository.class);
    private final ReviewFeedbackCounts feedback = mock(ReviewFeedbackCounts.class);
    private final ReviewCommandListener listener =
            new ReviewCommandListener(requests, sink, reviews, memberships, feedback);

    private static BotCommandReceivedEvent command(@Nullable String address) {
        return new BotCommandReceivedEvent(IntegrationKind.GITLAB, 11L, 22L, 1L, 33L, 44L, address);
    }

    @Test
    void shouldAnswerARefusedRequestWithItsReason() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ReviewRequestOutcomeDTO(
                        ReviewRequestStatus.REFUSED, null, ReviewRequestReason.REQUEST_COOLDOWN_ACTIVE));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: a review of this merge request was requested a short time"
                                + " ago. Ask again later.");
    }

    @Test
    void shouldAnswerThatHephaestusDoesNotReviewWorkByBots() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.BOT_WORK,
                        ReviewRequestReason.BOT_REVIEWER));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: it does not review work by bots.");
    }

    @Test
    void shouldAnswerAnAiChoiceRefusalWithoutNamingAnyonesChoice() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.MEMBER_AI_DECLINED,
                        ReviewRefusal.OWN_AI_CHOICE,
                        ReviewRequestReason.MEMBER_AI_DECLINED));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: an AI review is not available for this merge request now.");
    }

    @Test
    void shouldSayWhatToDoWhenTheAuthorOfACommitIsNotKnown() {
        assertThat(replyTo(ReviewRefusal.COMMIT_AUTHOR_UNKNOWN, ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN))
                .isEqualTo("Hephaestus did not start a review: it cannot match an email address in the commits of this"
                        + " merge request to a GitLab account. The person can add the address to their account, or the"
                        + " commit can use an address of that account. Ask again after the next sync.");
    }

    @Test
    void shouldSayThatTheCommitsCannotBeRead() {
        assertThat(replyTo(ReviewRefusal.COMMITS_UNREADABLE, ReviewRequestReason.COMMITS_UNREADABLE))
                .isEqualTo("Hephaestus did not start a review: it could not read the commits of this merge request. Ask"
                        + " again later.");
    }

    private String replyTo(ReviewRefusal refusal, ReviewRequestReason reason) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, refusal, reason));

        listener.on(command(ADDRESS));

        var reply = ArgumentCaptor.forClass(String.class);
        verify(sink).reply(eq(IntegrationKind.GITLAB), eq("44"), eq(11L), eq(22L), eq(ADDRESS), reply.capture());
        return reply.getValue();
    }

    /** The reply is public, so it does not tell the choice of the person who asked either. */
    @Test
    void shouldAnswerARequestOfAPersonWhoDeclinedAiWithTheSameReplyAsAMissingModel() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ReviewRequestOutcomeDTO(
                        ReviewRequestStatus.REFUSED, null, ReviewRequestReason.MEMBER_AI_DECLINED));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: an AI review is not available for this merge request now.");
    }

    @Test
    void shouldAnswerAMissingModelWithTheSameReplyAsAnAiChoiceRefusal() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.MODEL_UNAVAILABLE, "The review model is unavailable."));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: an AI review is not available for this merge request now.");
    }

    @Test
    void shouldNameAPullRequestAndAGitHubAccountWhenTheCommandCameFromGitHub() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new AccessForbiddenException("not linked"));

        listener.on(new BotCommandReceivedEvent(IntegrationKind.GITHUB, 11L, 22L, 1L, 33L, 44L, "acme/widgets#7"));

        verify(sink)
                .reply(
                        IntegrationKind.GITHUB,
                        "44",
                        11L,
                        22L,
                        "acme/widgets#7",
                        "Hephaestus did not start a review: only the author or an assignee of this pull request, or a"
                                + " workspace admin, can ask for a review, and only from a GitHub account that is linked"
                                + " to their Hephaestus account.");
    }

    @Test
    void shouldAskThePersonToAskAgainWhenThePracticesChangedDuringTheRequest() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(ReviewRequestRejected.Reason.PRACTICES_CHANGED, "changed"));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus did not start a review: the practices changed while it was being requested. Ask"
                                + " again.");
    }

    @Test
    void shouldAskThePersonToAskAgainWhenTheWorkChangedDuringTheRequest() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(ReviewRequestRejected.Reason.VERSION_CHANGED, "changed"));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        and(
                                startsWith("Hephaestus did not start a review: the "),
                                endsWith(" changed while it was being requested. Ask again.")));
    }

    @Test
    void shouldAnswerARequestThatThePersonMayNotMake() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new AccessForbiddenException("not linked"));

        listener.on(command(ADDRESS));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Hephaestus did not start a review: only the"));
    }

    @Test
    void shouldLeaveAnAcceptedRequestToItsFeedback() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ReviewRequestOutcomeDTO(ReviewRequestStatus.SUBMITTED, UUID.randomUUID(), null));

        listener.on(command(ADDRESS));

        verify(requests)
                .requestByComment(
                        eq(11L),
                        eq(22L),
                        any(),
                        any(),
                        eq(new ReviewRequest.CommentAnswer(IntegrationKind.GITLAB, 44L, ADDRESS)));
        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldNotAnswerAgainForACommentDeliveredAgain() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ReviewRequestOutcomeDTO(
                        ReviewRequestStatus.REFUSED, null, ReviewRequestReason.CONCURRENT_DUPLICATE));
        when(reviews.findByWorkspaceIdAndRequestKey(eq(11L), any())).thenReturn(Optional.of(mock(Review.class)));

        listener.on(command(ADDRESS));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    /** The review of the first delivery can reserve the last of the budget, or hold the workspace. */
    @ParameterizedTest
    @EnumSource(
            value = ReviewRequestRejected.Reason.class,
            names = {"BUDGET_UNAVAILABLE", "ERASURE_RUNNING"})
    void shouldNotAnswerAgainWhenTheReviewOfTheFirstDeliveryRejectsTheSecond(ReviewRequestRejected.Reason reason) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ReviewRequestRejected(reason, "refused"));
        when(reviews.findByWorkspaceIdAndRequestKey(eq(11L), any())).thenReturn(Optional.of(mock(Review.class)));
        var answers = new ArrayList<String>();
        ReviewCommandReplies replies = (kind, comment, workspaceId, itemId, address, text) -> answers.add(text);

        new ReviewCommandListener(requests, replies, reviews, memberships, feedback).on(command(ADDRESS));

        assertThat(answers).isEmpty();
    }

    @Test
    void shouldAnswerWhenTheReviewKeptEveryResult() {
        var review = requested(true, ReviewStatus.COMPLETE);

        listener.on(ended(review, 0, 3, 0));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Nothing that the practices read has changed since the last review"));
    }

    @Test
    void shouldSayItCouldNotReviewWhenAPracticeWasWithheldAndNoneMeasured() {
        listener.on(ended(requested(true, ReviewStatus.PARTIAL), 0, 2, 1));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Hephaestus could not review this merge request"));
    }

    @Test
    void shouldSayItCouldNotReviewWhenTheReviewEndedWithNothing() {
        listener.on(ended(requested(true, ReviewStatus.FAILED), 0, 0, 0));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Hephaestus could not review this merge request"));
    }

    @ParameterizedTest
    @EnumSource(
            value = ReviewStatus.class,
            names = {"COMPLETE", "PARTIAL"})
    void shouldGiveAReviewWithWithheldFeedbackTheAnswerOfOneWithNothingToSay(ReviewStatus status) {
        for (var onWork : List.of(OnWork.NONE, OnWork.WITHHELD)) {
            clearInvocations(sink);
            var review = requested(true, status);
            when(feedback.onWork(11L, review.getId())).thenReturn(onWork);

            listener.on(ended(review, 1, 2, 0));

            verify(sink)
                    .reply(
                            IntegrationKind.GITLAB,
                            "44",
                            11L,
                            22L,
                            ADDRESS,
                            "Hephaestus reviewed this merge request and has no comment to post here.");
        }
    }

    @Test
    void shouldNotAnswerWhileFeedbackIsPostedOrCanStillBe() {
        var review = requested(true, ReviewStatus.COMPLETE);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.POSSIBLE);

        listener.on(ended(review, 1, 2, 0));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldAnswerWhenTheLastFeedbackIsWithheldAfterTheReviewEnded() {
        var review = requested(true, ReviewStatus.COMPLETE);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.WITHHELD);
        ended(review, 1, 0, 0);

        listener.on(new CommentedReviewWorkSettled(review.getId(), 11L));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Hephaestus reviewed this merge request"));
    }

    @Test
    void shouldNotAnswerFeedbackThatIsWithheldWhileTheReviewRuns() {
        var review = requested(true, ReviewStatus.RUNNING);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.WITHHELD);
        ended(review, 1, 0, 0);

        listener.on(new CommentedReviewWorkSettled(review.getId(), 11L));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    /** The mentor decides after the review has ended, so its review has no feedback at that moment. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackProducer.class,
            names = {"MENTOR", "WORK_PLACE"})
    void shouldAnswerForAMentorThatPostsNothingOnlyOnceItDecided(FeedbackProducer producer) {
        var review = requested(true, ReviewStatus.COMPLETE, producer);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.NONE);

        listener.on(ended(review, 1, 0, 0));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());

        listener.on(new CommentedReviewWorkSettled(review.getId(), 11L));

        verify(sink)
                .reply(
                        IntegrationKind.GITLAB,
                        "44",
                        11L,
                        22L,
                        ADDRESS,
                        "Hephaestus reviewed this merge request and has no comment to post here.");
    }

    @Test
    void shouldNotAnswerWhenTheMentorDecidedToPostFeedback() {
        var review = requested(true, ReviewStatus.COMPLETE, FeedbackProducer.MENTOR);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.POSSIBLE);
        ended(review, 1, 0, 0);

        listener.on(new CommentedReviewWorkSettled(review.getId(), 11L));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldSayItCouldNotReviewWhenTheReviewStoppedAfterItMeasuredSomething() {
        var review = requested(true, ReviewStatus.FAILED);
        when(feedback.onWork(11L, review.getId())).thenReturn(OnWork.NONE);

        listener.on(ended(review, 1, 0, 0));

        verify(sink)
                .reply(
                        eq(IntegrationKind.GITLAB),
                        eq("44"),
                        eq(11L),
                        eq(22L),
                        eq(ADDRESS),
                        startsWith("Hephaestus could not review this merge request"));
    }

    @Test
    void shouldNotAnswerAReviewThatNoCommentRequested() {
        listener.on(ended(requested(false, ReviewStatus.COMPLETE), 0, 3, 0));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void shouldNotGuessWhichCommandAnEarlierReviewAnswered() {
        var review = requested(true, ReviewStatus.COMPLETE);
        ((ObjectNode) review.getChecks().path("commentAnswer")).remove("commentId");

        listener.on(ended(review, 0, 3, 0));

        verify(sink, never()).reply(any(), anyString(), anyLong(), anyLong(), anyString(), anyString());
    }

    private Review requested(boolean byComment, ReviewStatus status) {
        return requested(byComment, status, FeedbackProducer.LEGACY);
    }

    private Review requested(boolean byComment, ReviewStatus status, FeedbackProducer producer) {
        var checks = new JsonMapper().createObjectNode();
        if (byComment)
            checks.putObject("commentAnswer")
                    .put("kind", "GITLAB")
                    .put("commentId", 44L)
                    .put("address", ADDRESS);
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(11L)
                .itemId(22L)
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.REQUEST)
                .status(status)
                .feedbackProducer(producer)
                .checks(checks)
                .build();
        when(reviews.findByIdAndWorkspaceId(review.getId(), 11L)).thenReturn(Optional.of(review));
        return review;
    }

    private CommentRequestedReviewEnded ended(Review review, long judged, long reused, long withheld) {
        var counts = mock(ReviewItemRepository.StateCounts.class);
        lenient().when(counts.getJudged()).thenReturn(judged);
        lenient().when(counts.getReused()).thenReturn(reused);
        lenient().when(counts.getWithheld()).thenReturn(withheld);
        lenient().when(counts.getListed()).thenReturn(judged + reused + withheld);
        lenient().when(memberships.stateCounts(11L, review.getId())).thenReturn(counts);
        return new CommentRequestedReviewEnded(review.getId(), 11L);
    }
}
