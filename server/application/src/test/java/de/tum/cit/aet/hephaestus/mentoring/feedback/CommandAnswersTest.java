package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.contract.Message;
import de.tum.cit.aet.hephaestus.actions.contract.Messages;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.spi.SilenceReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews.CommentedReview;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews.CommentedReview.Did;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

/** The one public answer to a comment that asked for a review, when no feedback on the work answers it. */
class CommandAnswersTest extends BaseUnitTest {
    private static final String NOTHING_TO_POST =
            "The review of this merge request has ended. If you’re the author, you can check for feedback in Hephaestus.";
    private static final String ADDRESS = "gid://gitlab/MergeRequest/7 gid://gitlab/Discussion/abc";

    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final ReviewFeedbackRepository records = mock(ReviewFeedbackRepository.class);
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final Messages messages = mock(Messages.class);
    private final Evidence evidence = mock(Evidence.class);
    private final ItemOrigins origins = mock(ItemOrigins.class);
    private final ItemOrigins.References words = mock(ItemOrigins.References.class);
    private final CommandAnswers answers = new CommandAnswers(
            reviews,
            records,
            feedback,
            messages,
            evidence,
            origins,
            words,
            mock(OwnerScope.class),
            mock(ApplicationEventPublisher.class));
    private final UUID review = UUID.randomUUID();

    CommandAnswersTest() {
        var work = mock(Evidence.Work.class);
        lenient().when(work.connectionId()).thenReturn(8L);
        lenient().when(evidence.work(11L, 22L)).thenReturn(Optional.of(work));
        lenient().when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("scm.pull_request", "GITLAB"));
        lenient()
                .when(words.name("GITLAB", "scm.pull_request"))
                .thenReturn(new ItemOrigins.Name("merge request", "merge requests"));
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(SilenceReason.class)
    void shouldGiveTheSameAnswerForEveryReasonThatNoFeedbackWasPosted(@Nullable SilenceReason reason) {
        ended(Did.REVIEWED);
        var record = reason == null ? null : record(ReviewFeedbackState.SILENT, reason);

        assertThat(answer()).isEqualTo(NOTHING_TO_POST);
        if (record != null) verify(record, never()).getReason();
    }

    /** The writer that writes while the review runs stores a failed text as withheld feedback. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"RESULT_MARKED_INCORRECT", "ITEM_NOT_VISIBLE"})
    void shouldUseTheDecisionOnTheWorkWhenFeedbackWasWithheld(FeedbackStopReason stopped) {
        ended(Did.REVIEWED);
        record(ReviewFeedbackState.SILENT, SilenceReason.NO_FEEDBACK);
        stored(piece(FeedbackDestination.ON_WORK, FeedbackState.WITHHELD, stopped));

        assertThat(answer()).isEqualTo(NOTHING_TO_POST);
    }

    @ParameterizedTest
    @EnumSource(Did.class)
    void shouldWaitWhileTheRecordOfTheWorkIsOpen(Did did) {
        ended(did);
        record(ReviewFeedbackState.OPEN, null);

        assertNoAnswer();
    }

    @ParameterizedTest
    @EnumSource(value = FeedbackState.class, mode = EnumSource.Mode.EXCLUDE, names = "WITHHELD")
    void shouldNotAnswerWhileOnePieceForTheWorkIsNotWithheld(FeedbackState state) {
        ended(Did.REVIEWED);
        stored(
                piece(FeedbackDestination.ON_WORK, FeedbackState.WITHHELD, FeedbackStopReason.WORK_COPY_OFF),
                piece(FeedbackDestination.ON_WORK, state, null));

        assertNoAnswer();
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"RESULT_MARKED_INCORRECT", "ITEM_NOT_VISIBLE"})
    void shouldNotAnswerWhileTheRemovalOfAMarkCanPostTheFeedback(FeedbackStopReason stopped) {
        ended(Did.REVIEWED);
        stored(piece(FeedbackDestination.ON_WORK, FeedbackState.WITHHELD, stopped));

        assertNoAnswer();
    }

    @Test
    void shouldNotShowThatAPersonGetsFeedback() {
        ended(Did.REVIEWED);
        stored(
                piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null),
                piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.WITHHELD, FeedbackStopReason.NOT_COMPOSED));

        assertThat(answer()).isEqualTo(NOTHING_TO_POST);
    }

    @Test
    void shouldNotAnswerBeforeTheReviewEnds() {
        assertNoAnswer();
    }

    @Test
    void shouldSayThatTheWorkCouldNotBeReviewedAndNothingOfItsText() {
        ended(Did.NOT_REVIEWED);
        record(ReviewFeedbackState.SILENT, SilenceReason.NOT_WRITTEN);

        assertThat(answer())
                .isEqualTo("Hephaestus could not review this merge request this time, so it has no new feedback. The"
                        + " review in Hephaestus says why.");
    }

    @ParameterizedTest
    @EnumSource(NotStarted.class)
    void shouldSayWhyNoReviewStarted(NotStarted reason) {
        answers.notStarted(11L, 22L, command(IntegrationKind.GITLAB, ADDRESS), reason);

        assertThat(sent(IntegrationKind.GITLAB))
                .startsWith("Hephaestus did not start a review: ")
                .endsWith(".")
                .doesNotContain("pull request", "GitHub");
    }

    @Test
    void shouldNameNobodysChoiceWhenAiIsNotAvailable() {
        answers.notStarted(11L, 22L, command(IntegrationKind.GITLAB, ADDRESS), NotStarted.AI_UNAVAILABLE);

        assertThat(sent(IntegrationKind.GITLAB))
                .isEqualTo("Hephaestus did not start a review: an AI review is not available for this merge request"
                        + " now.");
    }

    /** Any tool can carry the answer, so the words come from its declaration. */
    @Test
    void shouldUseTheWordsOfTheToolThatCarriesTheAnswer() {
        var tool = new IntegrationKind("DRAW", IntegrationFamily.SCM, "Draw");
        when(origins.origin(11L, 22L)).thenReturn(new ItemOrigins.Origin("draw.sheet", "DRAW"));
        when(words.name("DRAW", "draw.sheet")).thenReturn(new ItemOrigins.Name("sheet", "sheets"));

        answers.notStarted(11L, 22L, command(tool, ADDRESS), NotStarted.NOT_ALLOWED);

        assertThat(sent(tool))
                .isEqualTo("Hephaestus did not start a review: only the author or an assignee of this sheet, or a"
                        + " workspace admin, can ask for a review, and only from a Draw account that is linked to their"
                        + " Hephaestus account.");
    }

    @Test
    void shouldStopAQueuedAnswerWhenTheWorkBelongsToAnotherConnection() {
        var owner = new CommandAnswerOwner(evidence);
        var original = new Message.Place("GITLAB", 8L, 22L, ADDRESS, "44");
        assertThat(owner.mayGo(11L, original)).isTrue();

        var other = mock(Evidence.Work.class);
        when(other.connectionId()).thenReturn(9L);
        when(evidence.work(11L, 22L)).thenReturn(Optional.of(other));
        assertThat(owner.mayGo(11L, original)).isFalse();
    }

    @Test
    void shouldNotAnswerWithoutAnAddress() {
        answers.notStarted(11L, 22L, command(IntegrationKind.GITLAB, null), NotStarted.OTHER);

        verify(messages, never()).want(any());
    }

    private static ReviewRequest.CommentAnswer command(IntegrationKind kind, @Nullable String address) {
        return new ReviewRequest.CommentAnswer(kind, 44L, address);
    }

    private void ended(Did did) {
        when(reviews.endedForComment(11L, review))
                .thenReturn(Optional.of(new CommentedReview(22L, command(IntegrationKind.GITLAB, ADDRESS), did)));
    }

    private ReviewFeedback record(ReviewFeedbackState state, @Nullable SilenceReason reason) {
        var record = mock(ReviewFeedback.class);
        when(record.getState()).thenReturn(state);
        if (reason != null) lenient().when(record.getReason()).thenReturn(reason.name());
        when(records.findByWorkspaceIdAndReviewIdAndAudience(11L, review, ReviewFeedbackAudience.WORK))
                .thenReturn(Optional.of(record));
        return record;
    }

    private void stored(Feedback... pieces) {
        when(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(11L, review))
                .thenReturn(List.of(pieces));
    }

    private static Feedback piece(
            FeedbackDestination destination, FeedbackState state, @Nullable FeedbackStopReason reason) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .destination(destination)
                .state(state)
                .stopReason(reason)
                .build();
    }

    private String answer() {
        answers.on(new CommentedReviewDecided(review, 11L));
        return sent(IntegrationKind.GITLAB);
    }

    private String sent(IntegrationKind kind) {
        var message = ArgumentCaptor.forClass(Message.class);
        verify(messages).want(message.capture());
        String text = message.getValue().text();
        // Waiting and earlier answers carry this key: another form of it would answer a comment twice.
        assertThat(message.getValue())
                .isEqualTo(new Message(
                        "review-command:11:" + kind + ":44",
                        11L,
                        new Message.Place(kind.name(), 8L, 22L, ADDRESS, "44"),
                        text));
        return text;
    }

    private void assertNoAnswer() {
        answers.on(new CommentedReviewDecided(review, 11L));
        verify(messages, never()).want(any());
    }
}
