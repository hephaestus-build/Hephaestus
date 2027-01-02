package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewEnded.NotStarted;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A person who asks for a review by a comment gets a review, or the shared session is told why none started. */
class ReviewCommandListenerTest extends BaseUnitTest {
    private static final ReviewRequest.CommentAnswer COMMAND =
            new ReviewRequest.CommentAnswer(IntegrationKind.GITLAB, 44L, "abc123def456");
    private static final BotCommandReceivedEvent EVENT =
            new BotCommandReceivedEvent(IntegrationKind.GITLAB, 11L, 22L, 1L, 33L, 44L, COMMAND.thread());

    private final ReviewRequestService requests = mock(ReviewRequestService.class);
    private final ReviewEnded ended = mock(ReviewEnded.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewCommandListener listener = new ReviewCommandListener(
            requests, ended, reviews, new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @ParameterizedTest
    @CsvSource({
        "REQUEST_COOLDOWN_ACTIVE,   REQUESTED_RECENTLY",
        "REQUESTER_QUOTA_EXHAUSTED, REQUESTER_LIMIT",
        "CONCURRENT_DUPLICATE,      ALREADY_RUNNING",
        "BOT_AUTHOR,                BOT_WORK",
        "GATE_WITHHELD,             REQUESTS_OFF",
        "PRACTICES_DISABLED,        REVIEWS_OFF",
        "MODEL_UNAVAILABLE,         AI_UNAVAILABLE",
        "MEMBER_AI_DECLINED,        AI_UNAVAILABLE",
        "MEMBER_AI_NOT_CHOSEN,      AI_UNAVAILABLE",
        "ALREADY_CURRENT,           OTHER"
    })
    void shouldTellWhyTheRequestWasRefused(ReviewRequestReason reason, NotStarted told) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenAnswer(call -> {
                    assertThat(OrganizationJobs.currentWorkspace()).contains(EVENT.workspaceId());
                    return new ReviewRequestOutcomeDTO(ReviewRequestStatus.REFUSED, null, reason);
                });

        listener.on(EVENT);

        verify(ended).notStarted(11L, 22L, COMMAND, told);
    }

    /** The answer is public. So the choice of a person, also of the one who asked, is told as a missing model. */
    @ParameterizedTest
    @MethodSource
    void shouldTellWhyTheRequestFailed(RuntimeException failure, NotStarted told) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(failure);

        listener.on(EVENT);

        verify(ended).notStarted(11L, 22L, COMMAND, told);
    }

    /** Nobody answers after the last retry of an event, so also a failure that can pass is told at once. */
    @ParameterizedTest
    @EnumSource(ItemCaptureCode.class)
    void shouldTellThatTheWorkCouldNotBeReadWhateverTheCause(ItemCaptureCode code) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(new ItemCaptureException(code, "not available"));

        listener.on(EVENT);

        verify(ended).notStarted(11L, 22L, COMMAND, NotStarted.WORK_UNREADABLE);
    }

    static Stream<Arguments> shouldTellWhyTheRequestFailed() {
        return Stream.of(
                Arguments.of(new AccessForbiddenException("not linked"), NotStarted.NOT_ALLOWED),
                Arguments.of(new EntityNotFoundException("Item", "22"), NotStarted.WORK_UNREADABLE),
                Arguments.of(new InvalidInputException("private detail"), NotStarted.OTHER),
                Arguments.of(
                        new ReviewRequestRejected(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE, "No model."),
                        NotStarted.AI_UNAVAILABLE),
                Arguments.of(
                        new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.MEMBER_AI_DECLINED,
                                ReviewRefusal.OWN_AI_CHOICE,
                                ReviewRequestReason.MEMBER_AI_DECLINED),
                        NotStarted.AI_UNAVAILABLE),
                Arguments.of(
                        new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                                ReviewRefusal.BOT_WORK,
                                ReviewRequestReason.BOT_AUTHOR),
                        NotStarted.BOT_WORK),
                Arguments.of(
                        new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_PRACTICE),
                        NotStarted.NO_PRACTICE),
                Arguments.of(
                        new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                                ReviewRefusal.COMMIT_AUTHOR_UNKNOWN,
                                ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN),
                        NotStarted.COMMIT_AUTHOR_UNKNOWN),
                Arguments.of(
                        new ReviewRequestRejected(
                                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                                ReviewRefusal.COMMITS_UNREADABLE,
                                ReviewRequestReason.COMMITS_UNREADABLE),
                        NotStarted.COMMITS_UNREADABLE),
                Arguments.of(
                        new ReviewRequestRejected(ReviewRequestRejected.Reason.PRACTICES_CHANGED, "changed"),
                        NotStarted.PRACTICES_CHANGED),
                Arguments.of(
                        new ReviewRequestRejected(ReviewRequestRejected.Reason.VERSION_CHANGED, "changed"),
                        NotStarted.WORK_CHANGED),
                Arguments.of(
                        new ReviewRequestRejected(ReviewRequestRejected.Reason.REQUEST_CONFLICT, "busy"),
                        NotStarted.ALREADY_RUNNING));
    }

    @Test
    void shouldLeaveTheAnswerToTheReviewThatStarted() {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenReturn(new ReviewRequestOutcomeDTO(ReviewRequestStatus.SUBMITTED, UUID.randomUUID(), null));

        listener.on(EVENT);

        verify(requests).requestByComment(eq(11L), eq(22L), any(), any(), eq(COMMAND));
        verify(ended, never()).notStarted(anyLong(), anyLong(), any(), any());
    }

    /** The other delivery of the same comment started a review, whichever check then refuses this one. */
    @ParameterizedTest
    @MethodSource
    void shouldNotTellThatNoReviewStartedWhenTheCommentAlreadyStartedOne(RuntimeException refusal) {
        when(requests.requestByComment(anyLong(), anyLong(), any(), any(), any()))
                .thenThrow(refusal);
        when(reviews.findByWorkspaceIdAndRequestKey(eq(11L), any())).thenReturn(Optional.of(mock(Review.class)));

        listener.on(EVENT);

        verify(ended, never()).notStarted(anyLong(), anyLong(), any(), any());
    }

    static Stream<RuntimeException> shouldNotTellThatNoReviewStartedWhenTheCommentAlreadyStartedOne() {
        return Stream.of(
                new ReviewRequestRejected(ReviewRequestRejected.Reason.BUDGET_UNAVAILABLE, "busy"),
                new ReviewRequestRejected(ReviewRequestRejected.Reason.REQUEST_CONFLICT, "busy"),
                new ReviewRequestRejected(ReviewRequestRejected.Reason.ERASURE_RUNNING, "busy"));
    }
}
