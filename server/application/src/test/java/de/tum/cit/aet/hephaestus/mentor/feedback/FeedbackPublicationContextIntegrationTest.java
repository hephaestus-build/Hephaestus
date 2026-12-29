package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.LiveHead;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendTransactions;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * A public piece may begin a provider write only while the communication its composer read on the same work, for the
 * same person, is unchanged and no other review's write has an unknown outcome.
 */
class FeedbackPublicationContextIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    FeedbackPublicationContext publication;

    @Autowired
    FeedbackHistoryQuery history;

    @Autowired
    ResultMarkService marks;

    @Test
    void shouldWithholdAPieceComposedBeforeAnotherReviewPostedOnTheSameWork() {
        UUID review = review();
        String read = contextFor(review);
        sibling(developerId, itemId, FeedbackCopyState.POSTED);
        var piece = publicPiece(review, "Name the missing failure case.", read);
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isZero();
        assertWithheld(piece, FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
    }

    @Test
    void shouldSayTheSamePointInANewCommentAfterTheIncorrectMarkEnds() {
        long ws = workspace.getId();
        UUID nextReview = review();
        String empty = contextFor(nextReview);
        prepare(false);
        sender.send(ws, feedbackId);
        var earlier = children().getFirst();
        assertThat(contextFor(nextReview)).isNotEqualTo(empty);
        UUID mark = mark(supportingResult.getId());
        settleRetraction();
        remove(mark);

        assertThat(contextFor(nextReview)).isEqualTo(empty);
        assertThat(history.deliveredOnWork(ws, itemId, developerId, nextReview, 10))
                .noneMatch(entry -> entry.feedbackId().equals(feedbackId) && entry.publicHistory() != null);
        var next = publicPiece(nextReview, Objects.requireNonNull(current().getBody()), contextFor(nextReview));
        newSender().send(ws, next);

        assertThat(provider.summaryCreates).isEqualTo(2);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(ws, next))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
                    assertThat(copy.getExternalRef()).isNotEqualTo(earlier.getExternalRef());
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepAdviceWhenARetractionFindsTheCommentAlreadyMissing(boolean restoreUnconfirmed) {
        long ws = workspace.getId();
        UUID nextReview = review();
        String empty = contextFor(nextReview);
        prepare(false);
        sender.send(ws, feedbackId);
        var earlier = children().getFirst();
        String said = contextFor(nextReview);
        assertThat(said).isNotEqualTo(empty);
        if (restoreUnconfirmed) {
            UUID firstMark = mark(supportingResult.getId());
            settleRetraction();
            remove(firstMark);
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE comment_placement SET readback='TRANSIENT', seen='UNKNOWN' WHERE copy_id=?",
                            earlier.getId());
        }
        provider.physical.remove(earlier.getId());

        UUID mark = mark(supportingResult.getId());
        settleRetraction();
        assertThat(children().getFirst().shownState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(context.getBean(FeedbackReadService.class)
                        .detail(ws, feedbackId)
                        .markedComment())
                .isNull();
        remove(mark);

        var missing = children().getFirst();
        assertThat(missing.deletedOnWork()).isTrue();
        assertThat(missing.countsAsSaidOnWork()).isTrue();
        assertThat(missing.restoreUnconfirmed()).isFalse();
        assertThat(contextFor(nextReview)).isEqualTo(said);
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.updates).isEqualTo(restoreUnconfirmed ? 2 : 1);
    }

    @Test
    void shouldPostAPieceWhoseComposerAlreadyReadTheOtherReviewsFeedback() {
        sibling(developerId, itemId, FeedbackCopyState.POSTED);
        UUID review = review();
        var piece = publicPiece(review, "Name the missing failure case.", contextFor(review));
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(feedback.findById(piece).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldHoldACreateWhileAnotherReviewsWriteHasNoKnownOutcomeEvenAfterItsSendSettled() {
        UUID review = review();
        var piece = publicPiece(review, "Name the missing failure case.", contextFor(review));
        var other = sibling(developerId, itemId, FeedbackCopyState.WRITE_STARTED);
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET readback='UNKNOWN' WHERE owner_id=?", other.getId());
        settledSend(other);
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isZero();
        assertWithheld(piece, FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED);
    }

    @Test
    void shouldReleaseTheHoldOnlyWhenTheOtherWriteIsProvedAbsent() {
        UUID review = review();
        var piece = publicPiece(review, "Name the missing failure case.", contextFor(review));
        var other = sibling(developerId, itemId, FeedbackCopyState.WRITE_STARTED);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state='FAILED', readback='ABSENT' WHERE owner_id=?",
                        other.getId());
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldEndWithheldForTheGateReasonAndReleaseTheWorkWhenTheFenceRefusesAfterStaging() {
        prepare(true);
        var staging = new StagingProvider();
        staging.afterStaging = () -> refuse(feedbackId, FeedbackStopReason.REVIEWED_VERSION_CHANGED);
        newSender(staging).send(workspace.getId(), feedbackId);

        assertThat(staging.drafts).isEmpty();
        assertThat(staging.published).isEmpty();
        assertRefusedAfterStaging(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
        assertNextPackageDelivers(staging);
    }

    @Test
    void shouldRemoveTheLeftoverDraftOnTheNextAttemptWhenTheCleanupAfterARefusalDidNotRun() {
        prepare(true);
        var staging = new StagingProvider();
        staging.afterStaging = () -> refuse(feedbackId, FeedbackStopReason.RESULT_MARKED_INCORRECT);
        staging.discardFails = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(staging.drafts).hasSize(2);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED));

        staging.discardFails = false;
        settledWrites();
        due();
        newSender(staging).send(workspace.getId(), feedbackId);

        assertThat(staging.drafts).isEmpty();
        assertThat(staging.published).isEmpty();
        assertNotFound();
        assertNextPackageDelivers(staging);
    }

    @Test
    void shouldNeverProveACopyAbsentWhileItsNotifyingRequestMayStillLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getWriteSentAt()).isNotNull();
        });

        // Readback finds nothing while the request may still land: the copies stay unresolved, and the send waits.
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
        });

        // The request lands late, and the next readback finds it: one delivery, never a second post.
        staging.land();
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(staging.submissions).isEqualTo(1);
    }

    @Test
    void shouldNeverProveACopyAbsentWhileADraftCreationMayStillLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseStaging = true;
        newSender(staging).send(workspace.getId(), feedbackId);

        // Readback finds no draft yet, and the creation may still commit: the copies stay unresolved.
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED));

        // The draft commits late; once no request can land any more, readback deletes it and proves the copies absent.
        staging.landDrafts();
        settledWrites();
        due();
        newSender(staging).send(workspace.getId(), feedbackId);
        assertThat(staging.drafts).isEmpty();
        assertNotFound();
    }

    @Test
    void shouldWaitAFullSettleTimeForACopyWhoseWriteAnEarlierReleaseSentUnrecorded() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        staging.inFlight.clear();
        // As an earlier release left it: the write started, and nobody recorded when it was sent.
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET write_sent_at = NULL WHERE owner_id = ?", feedbackId);

        due();
        newSender(staging).send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(copy.getWriteSentAt()).isNotNull();
        });
    }

    @Test
    void shouldProveACopyAbsentOnceItsNotifyingRequestCanNoLongerLand() {
        prepare(true);
        var staging = new StagingProvider();
        staging.loseNotify = true;
        newSender(staging).send(workspace.getId(), feedbackId);
        // The request ended without publishing anything, and the settle time has passed.
        staging.inFlight.clear();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_sent_at = ? WHERE owner_id = ?",
                        Timestamp.from(Instant.now()
                                .minus(FeedbackSendTransactions.WRITE_SETTLED)
                                .minusSeconds(60)),
                        feedbackId);

        due();
        newSender(staging).send(workspace.getId(), feedbackId);

        assertNotFound();
    }

    /** The refusal decides nothing about copies that may have been on the work: withheld would say never sent. */
    private void assertNotFound() {
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getStopReason()).isNull();
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isNotNull();
        });
    }

    private void assertRefusedAfterStaging(FeedbackStopReason reason) {
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(reason);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(reason);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isNull();
            assertThat(copy.getLastError()).isNull();
        });
    }

    private void assertNextPackageDelivers(StagingProvider staging) {
        UUID review = review();
        var next = publicPiece(review, "Name the missing failure case.", contextFor(review));
        newSender(staging).send(workspace.getId(), next);
        assertThat(feedback.findById(next).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(staging.published).containsOnlyKeys(FeedbackIds.copy(next, FeedbackCopyKind.SUMMARY, 0));
        assertThat(staging.submissions).isEqualTo(1);
    }

    /** The gate refuses this piece from now on, as it would after the reason arose; it allows every other piece. */
    private void refuse(UUID piece, FeedbackStopReason reason) {
        doAnswer(call -> {
                    Feedback row = call.getArgument(0);
                    FeedbackCheckStage stage = call.getArgument(1);
                    return row.getId().equals(piece)
                            ? new FeedbackCheck(
                                    stage,
                                    false,
                                    reason,
                                    Instant.now(),
                                    new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false))
                            : allowed(stage);
                })
                .when(gate)
                .evaluate(any(), any());
    }

    /**
     * Stages a package as private drafts that notify nobody, then publishes it with one submission, as GitHub and
     * GitLab do. A stop before the submission deletes the drafts; readback deletes a draft that a stop left behind.
     */
    private static final class StagingProvider implements InlineCommentWriter {
        final Map<UUID, String> drafts = new LinkedHashMap<>();
        final Map<UUID, String> published = new LinkedHashMap<>();
        final Map<UUID, String> inFlight = new LinkedHashMap<>();
        int submissions;
        boolean discardFails;

        /** The next notifying request loses its answer and stays in flight until {@link #land}. */
        boolean loseNotify;

        /** The next staging request loses its answer, and its drafts appear only at {@link #landDrafts}. */
        boolean loseStaging;

        final Map<UUID, String> lateDrafts = new LinkedHashMap<>();

        @Nullable
        Runnable afterStaging;

        @Override
        public IntegrationKind kind() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public LiveHead liveHead(CommentTarget target) {
            return LiveHead.CURRENT;
        }

        @Override
        public CopyWriteResult postPackage(CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
            if (!fence.beforeCreate(publication.copyIds(), List.of())) return CopyWriteResult.of(List.of());
            if (loseStaging) {
                publication.copyIds().forEach(id -> lateDrafts.put(id, "draft"));
                return publication.attempted();
            }
            publication.copyIds().forEach(id -> drafts.put(id, "draft"));
            var hook = afterStaging;
            afterStaging = null;
            if (hook != null) hook.run();
            if (!fence.beforeNotify())
                return discard(publication.copyIds())
                        ? publication.notSent(CopyNotSentReason.DRAFTS_DISCARDED)
                        : publication.attempted();
            submissions++;
            if (loseNotify) {
                publication.copyIds().forEach(id -> inFlight.put(id, Objects.requireNonNull(drafts.remove(id))));
                return publication.attempted();
            }
            publication.copyIds().forEach(id -> published.put(id, Objects.requireNonNull(drafts.remove(id))));
            return CopyWriteResult.of(receipts(publication));
        }

        /** The staging requests complete on the provider after their answers were lost. */
        void landDrafts() {
            drafts.putAll(lateDrafts);
            lateDrafts.clear();
        }

        /** The request in flight completes on the provider, after its answer was lost. */
        void land() {
            published.putAll(inFlight);
            inFlight.clear();
        }

        @Override
        public @Nullable List<CopyReceipt> findPosted(CommentTarget target, CommentBatch publication) {
            return discard(publication.copyIds()) ? receipts(publication) : null;
        }

        private boolean discard(List<UUID> ids) {
            if (discardFails) return false;
            ids.forEach(drafts::remove);
            return true;
        }

        private List<CopyReceipt> receipts(CommentBatch publication) {
            return publication.copyIds().stream()
                    .filter(published::containsKey)
                    .map(id -> new CopyReceipt(
                            id, CopyDisposition.POSTED, id.toString(), "https://example.test/" + id, true, null))
                    .toList();
        }

        @Override
        public List<CopyUpdateReceipt> retract(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> delete(CommentTarget target, List<CopyReceipt> copies) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CopyUpdateReceipt> editOwn(CommentTarget target, List<OwnedEdit> notes) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void shouldNotLetOtherPeopleOrOtherWorkContend() {
        UUID review = review();
        var piece = publicPiece(review, "Name the missing failure case.", contextFor(review));
        var otherDeveloper = persistUser("mentor");
        ensureMembership(workspace, otherDeveloper, Membership.WorkspaceRole.MEMBER);
        long otherPerson = accountId(otherDeveloper);
        sibling(otherPerson, itemId, FeedbackCopyState.POSTED);
        sibling(otherPerson, itemId, FeedbackCopyState.WRITE_STARTED);
        sibling(developerId, otherItem(), FeedbackCopyState.POSTED);
        sibling(developerId, otherItem(), FeedbackCopyState.WRITE_STARTED);
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldTreatAWithdrawalAfterTheReadAsChangedHistory() {
        var other = sibling(developerId, itemId, FeedbackCopyState.POSTED);
        UUID review = review();
        var piece = publicPiece(review, "Name the missing failure case.", contextFor(review));
        withdraw(other);
        newSender().send(workspace.getId(), piece);
        assertThat(provider.summaryCreates).isZero();
        assertWithheld(piece, FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
    }

    @Test
    void shouldCheckAnUntokenedPieceAgainstEmptyHistoryInsteadOfPassingIt() {
        prepare(false);
        sibling(developerId, itemId, FeedbackCopyState.POSTED);
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertWithheld(feedbackId, FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
    }

    @Test
    void shouldTellAMissingReviewFromAMissingRecordAndAMissingContextWhenItChecksAPreparedPiece() {
        UUID untraced = review();
        UUID uncontexted = review();
        var withoutContext = publicPiece(uncontexted, "Name the missing failure case.", null);
        sibling(developerId, itemId, FeedbackCopyState.POSTED);
        UUID tokened = review();
        var withContext = publicPiece(tokened, "Name the missing failure case.", contextFor(tokened));

        assertThatThrownBy(() -> refusal(unprepared(UUID.randomUUID())))
                .as("a piece whose review is missing has no record to compare")
                .isInstanceOf(NoSuchElementException.class);
        assertThat(refusal(unprepared(untraced)))
                .as("a review that recorded no composition for the piece stands for an empty history")
                .contains(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
        assertThat(refusal(feedback.findById(withoutContext).orElseThrow()))
                .as("a record without a context stands for an empty history")
                .contains(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
        assertThat(refusal(feedback.findById(withContext).orElseThrow())).isEmpty();
    }

    @Test
    void shouldDecideFromOneSnapshotWhenAReceiptCommitsAroundTheDecision() throws Exception {
        var other = sibling(developerId, itemId, FeedbackCopyState.WRITE_STARTED);
        UUID review = review();
        String read = contextFor(review);
        UUID copy = FeedbackIds.copy(other.getId(), FeedbackCopyKind.SUMMARY, 0);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var receipt = CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    assertThat(copies.confirmPosted(
                                    workspace.getId(),
                                    other.getId(),
                                    copy,
                                    AT.plusSeconds(5),
                                    "late-receipt",
                                    "https://example.test/late-receipt",
                                    FeedbackCopyKind.SUMMARY.name(),
                                    null))
                            .isEqualTo(1);
                    holding.countDown();
                    await(release);
                }));
        await(holding);
        // Before the receipt commits: the old context, with the write still unresolved.
        assertThat(refusal(review, read)).contains(FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED);
        release.countDown();
        receipt.get(10, TimeUnit.SECONDS);
        // After it commits: the write is resolved, and the context it changed no longer matches.
        assertThat(refusal(review, read)).contains(FeedbackStopReason.PUBLIC_HISTORY_CHANGED);
    }

    @Test
    void shouldHoldASecondWriteOnTheWorkUntilTheFirstHasSettled() {
        UUID firstReview = review(itemId);
        UUID secondReview = review(itemId);
        long elsewhere = otherItem();
        UUID elsewhereReview = review(elsewhere);
        var first = publicPiece(firstReview, itemId, "Name the missing failure case.", contextFor(firstReview, itemId));
        var unrelated = publicPiece(
                elsewhereReview, elsewhere, "Explain the retry limit.", contextFor(elsewhereReview, elsewhere));
        assertThat(transactions.claim(workspace.getId(), first, owner(first))).isNotNull();
        assertThat(fence(first)).isTrue();
        // Queued after the first write started, so the newer copy cannot supersede it (MonotoneCopyTest).
        var second =
                publicPiece(secondReview, itemId, "Cover the empty input as well.", contextFor(secondReview, itemId));

        // Every write on one work shares that work's lane, so the second cannot start while the first runs.
        assertThat(executionLane(second)).isEqualTo(executionLane(first));
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, executionLane(second), context))
                .isEmpty();
        // Another work's write has its own lane and does not wait.
        assertThat(executionLane(unrelated)).isNotEqualTo(executionLane(first));
        assertThat(transactions.claim(workspace.getId(), unrelated, owner(unrelated)))
                .isNotNull();
        assertThat(fence(unrelated)).isTrue();

        var copy = FeedbackIds.copy(first, FeedbackCopyKind.SUMMARY, 0);
        provider.physical.put(copy, "Name the missing failure case.");
        transactions.receipt(
                workspace.getId(),
                first,
                owner(first),
                List.of(new CopyReceipt(
                        copy,
                        CopyDisposition.POSTED,
                        copy.toString(),
                        "https://example.test/comments/" + copy,
                        true,
                        null)));
        finishSend(first, owner(first), false);
        assertThat(copies.findById(FeedbackIds.copy(second, FeedbackCopyKind.SUMMARY, 0))
                        .orElseThrow()
                        .getWriteStartedAt())
                .isNull();
        assertThat(claimSend(second).idempotencyKey()).startsWith("feedback:" + second + ":");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHoldASecondFenceOnTheWorksItemLockUntilTheFirstCommits(boolean sameDeveloper) throws Exception {
        UUID firstReview = review(itemId);
        UUID secondReview = review(itemId);
        long elsewhere = otherItem();
        UUID elsewhereReview = review(elsewhere);
        long firstDeveloper = developerId;
        if (!sameDeveloper) developerId = anotherMember("Second author");
        // A newer copy supersedes an unstarted older one in its copy lane (MonotoneCopyTest), so the piece whose
        // fence writes first is prepared last.
        var second =
                publicPiece(secondReview, itemId, "Cover the empty input as well.", contextFor(secondReview, itemId));
        developerId = firstDeveloper;
        var first = publicPiece(firstReview, itemId, "Name the missing failure case.", contextFor(firstReview, itemId));
        var unrelated = publicPiece(
                elsewhereReview, elsewhere, "Explain the retry limit.", contextFor(elsewhereReview, elsewhere));
        // An earlier release queued each send on its feedback's own lane, and no migration moves a queued send. That
        // send can fence beside a send on the work's lane: only the work's item lock orders the two.
        jdbc.update(
                "DELETE FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)",
                workspace.getId(),
                "feedback:" + second + ":");
        queueSend(second, FeedbackSendAction.POST);
        assertThat(executionLane(second)).isNotEqualTo(executionLane(first));
        for (var piece : List.of(first, second, unrelated))
            assertThat(transactions.claim(workspace.getId(), piece, owner(piece)))
                    .isNotNull();
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holdingPid = new AtomicInteger();
        // The first fence pauses inside its own transaction, after it holds the work's item lock.
        doAnswer(call -> {
                    Feedback row = call.getArgument(0);
                    FeedbackCheckStage stage = call.getArgument(1);
                    if (row.getId().equals(first) && stage == FeedbackCheckStage.EGRESS) {
                        holdingPid.set(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        holding.countDown();
                        await(release);
                    }
                    return allowed(stage);
                })
                .when(gate)
                .evaluate(any(), any());
        var fences = new ArrayList<CompletableFuture<Boolean>>();
        var firstFence = CompletableFuture.supplyAsync(() -> fence(first));
        fences.add(firstFence);
        try {
            await(holding);
            var secondFence = CompletableFuture.supplyAsync(() -> fence(second));
            fences.add(secondFence);
            // Match the actual holder's backend, so an unrelated lock waiter cannot satisfy this proof.
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> Objects.requireNonNull(jdbc.queryForObject(
                                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                            + " AND wait_event_type = 'Lock' AND ? = ANY(pg_blocking_pids(pid))"
                                            + " AND query ILIKE '%from item%'",
                                    Long.class, holdingPid.get()))
                            > 0);
            assertThat(secondFence).isNotDone();
            // Another work's write does not wait for this work's lock.
            assertThat(fence(unrelated)).isTrue();
            release.countDown();
            assertThat(firstFence.get(20, TimeUnit.SECONDS)).isTrue();
            var secondCopy = FeedbackIds.copy(second, FeedbackCopyKind.SUMMARY, 0);
            if (sameDeveloper) {
                // The second fence sees the first write in its developer's history, which it no longer settles.
                assertThat(secondFence.get(20, TimeUnit.SECONDS)).isFalse();
                assertWithheld(second, FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED);
                assertThat(copies.findById(secondCopy).orElseThrow().getWriteStartedAt())
                        .isNull();
            } else {
                // A publication context covers only the developers it names, so another developer's write leaves it
                // unchanged: the second write starts, after the first one committed.
                assertThat(secondFence.get(20, TimeUnit.SECONDS)).isTrue();
                assertThat(copies.findById(secondCopy).orElseThrow().getWriteStartedAt())
                        .isNotNull();
            }
        } finally {
            release.countDown();
            for (var future : fences) future.get(20, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @EnumSource(LookupPresence.class)
    void shouldRecheckAnUnknownWriteOnlyByReadingItBack(LookupPresence presence) {
        settledUnknown();
        var summary = children().getFirst();
        if (presence == LookupPresence.FOUND)
            provider.physical.put(summary.getId(), current().getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;
        store.recheck(workspace.getId(), feedbackId, developerId);
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.getFirst().getId()).isEqualTo(summary.getId());
        assertThat(after.getFirst().getWriteKey()).isEqualTo(summary.getWriteKey());
        assertThat(after.getFirst().getWriteStartedAt()).isEqualTo(summary.getWriteStartedAt());
        assertThat(after.getFirst().getState())
                .isEqualTo(
                        switch (presence) {
                            case FOUND -> FeedbackCopyState.POSTED;
                            case ABSENT -> FeedbackCopyState.FAILED;
                            case UNKNOWN -> FeedbackCopyState.WRITE_STARTED;
                        });
        // A recheck only reads the started write back; it leaves the planned note to a later send.
        assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(after.get(1).getWriteStartedAt()).isNull();
        var send = sends.findById(feedbackId).orElseThrow();
        if (presence == LookupPresence.UNKNOWN)
            assertThat(send.getAttempts()).as("the readback is a new send").isOne();
        else if (presence == LookupPresence.FOUND) {
            // The settled readback queues the post of the planned note.
            assertThat(send.getAction()).isEqualTo(FeedbackSendAction.POST);
            assertThat(send.getState()).isEqualTo(FeedbackSendState.PENDING);
        }
    }

    @ParameterizedTest
    @EnumSource(LookupPresence.class)
    void shouldRecheckAWithdrawnUnknownWriteWithoutCreatingAnotherCopy(LookupPresence presence) {
        settledUnknown();
        var summary = children().getFirst();
        withdraw();
        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        UUID nextReview = review();
        String priorContext = contextFor(nextReview);
        if (presence == LookupPresence.FOUND)
            provider.physical.put(summary.getId(), current().getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;

        store.recheck(workspace.getId(), feedbackId, developerId);
        assertThat(recheckAudit(workspace.getId()))
                .singleElement()
                .satisfies(row -> assertThat(
                                Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))))
                                        .path("withdrawn")
                                        .asBoolean())
                        .isTrue());
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.getFirst().getId()).isEqualTo(summary.getId());
        assertThat(after.getFirst().getWriteKey()).isEqualTo(summary.getWriteKey());
        assertThat(after.getFirst().getWriteStartedAt()).isEqualTo(summary.getWriteStartedAt());
        // A withdrawn piece keeps its unsent note planned and unsent, so a restore can still send it
        // (FeedbackCopyDeliveryIntegrationTest.shouldKeepAnUnsentCopyWithdrawnAndMakeItRetryableAfterRestore).
        assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(after.get(1).getWriteStartedAt()).isNull();
        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        if (presence == LookupPresence.FOUND) {
            var correction = sends.findById(feedbackId).orElseThrow();
            assertThat(correction.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
            assertThat(correction.getState()).isEqualTo(FeedbackSendState.PENDING);
            due();
            newSender().send(workspace.getId(), feedbackId);
            assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(provider.updates).isEqualTo(1);
            assertThat(provider.summaryCreates).isZero();
            assertThat(provider.noteCreates).isZero();
        } else if (presence == LookupPresence.ABSENT) {
            assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(after.getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            var next = publicPiece(nextReview, "Cover the empty input as well.", priorContext);
            newSender().send(workspace.getId(), next);
            assertThat(provider.summaryCreates).isEqualTo(1);
            assertThat(feedback.findById(next).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
        } else {
            assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(after.getFirst().getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
            var next = publicPiece(nextReview, "Cover the empty input as well.", priorContext);
            newSender().send(workspace.getId(), next);
            assertWaitsForProof(next);
            assertThat(provider.summaryCreates).isZero();
            assertThat(provider.noteCreates).isZero();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "WITHDRAWAL, FOUND",
        "WITHDRAWAL, ABSENT",
        "WITHDRAWAL, UNKNOWN",
        "INCORRECT_MARK, FOUND",
        "INCORRECT_MARK, ABSENT",
        "INCORRECT_MARK, UNKNOWN"
    })
    void shouldSettleAnUnknownNoteBeforeTheRetractionOfItsPostedSummary(
            Correction correction, LookupPresence presence) {
        prepare(true);
        var summary = children().getFirst();
        var note = children().get(1);
        settledPartialPackage(summary, note);
        var started = children().get(1);
        if (correction == Correction.WITHDRAWAL) withdraw();
        else markedIncorrect();
        // The retraction replaced the post, and waits until the started note is proved (ADR 0151 decision 2).
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(Boolean.TRUE.equals(new TransactionTemplate(transactionManager)
                        .execute(status -> sendQueue.awaitingWriteProof(
                                sends.findById(feedbackId).orElseThrow()))))
                .isTrue();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.updates).isZero();
        if (presence == LookupPresence.FOUND) provider.physical.put(note.getId(), note.getBody());
        provider.readback = presence == LookupPresence.UNKNOWN ? LookupPresence.UNKNOWN : LookupPresence.FOUND;

        assertThatCode(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .doesNotThrowAnyException();
        assertThat(recheckAudit(workspace.getId())).singleElement().satisfies(row -> {
            assertThat(Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("old_value"))))
                            .path("action")
                            .asString())
                    .isEqualTo("RETRACT");
            assertThat(Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))))
                            .path("action")
                            .asString())
                    .isEqualTo("POST");
        });
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var after = children();
        assertThat(after.get(1).getId()).isEqualTo(started.getId());
        assertThat(after.get(1).getWriteKey()).isEqualTo(started.getWriteKey());
        assertThat(after.get(1).getWriteStartedAt()).isEqualTo(started.getWriteStartedAt());
        switch (presence) {
            case FOUND -> {
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
                settleRetraction();
                assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
                assertThat(provider.physical).containsEntry(note.getId(), "This feedback was withdrawn.");
                assertThat(provider.summaryCreates).isZero();
                assertThat(provider.noteCreates).isZero();
            }
            case ABSENT -> {
                // The mark refuses the note now, but the note may have been on the work, so it is not withheld.
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
                assertThat(after.get(1).getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
                settleRetraction();
                assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
                UUID nextReview = review();
                var next = publicPiece(nextReview, "Cover the empty input as well.", contextFor(nextReview));
                newSender().send(workspace.getId(), next);
                assertThat(provider.summaryCreates).isEqualTo(1);
                assertThat(feedback.findById(next).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
            }
            case UNKNOWN -> {
                assertThat(after.get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
                assertThat(after.get(1).getReadback()).isNotEqualTo(FeedbackCopyReadback.ABSENT);
                assertThat(after.getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
                UUID nextReview = review();
                var next = publicPiece(nextReview, "Cover the empty input as well.", contextFor(nextReview));
                newSender().send(workspace.getId(), next);
                assertWaitsForProof(next);
                assertThat(provider.summaryCreates).isZero();
            }
        }
    }

    @Test
    void shouldRefuseARecheckWithoutAnUnknownWriteOrWhileItsSendIsOpen() {
        prepare(true);
        assertThatThrownBy(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        settledUnknownFromPrepared();
        store.recheck(workspace.getId(), feedbackId, developerId);
        assertThatThrownBy(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        // Only the accepted request reached the audit trail; the refused ones rolled back.
        assertThat(recheckAudit(workspace.getId())).hasSize(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @WithAdminUser
    void shouldRecordWhoAskedForARecheckOnTheConfigurationAuditTrail(boolean withdrawn) {
        settledUnknown();
        if (withdrawn) withdraw();
        client.post()
                .uri(route() + "/" + feedbackId + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody()
                .jsonPath("$.state")
                .exists();
        var rows = recheckAudit(workspace.getId());
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.get("actor_account_id")).isEqualTo(developerId);
            assertThat(row.get("entity_id")).isEqualTo(feedbackId.toString());
            assertThat(row.get("action")).isEqualTo("UPDATED");
            assertThat(row.get("occurred_at")).isNotNull();
            var snapshot = Objects.requireNonNull(mapper.readTree(String.valueOf(row.get("new_value"))));
            assertThat(snapshot.path("state").asString()).isEqualTo("PENDING");
            assertThat(snapshot.path("withdrawn").asBoolean()).isEqualTo(withdrawn);
        });
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
    }

    @Test
    @WithAdminUser
    void shouldNotRecheckAnotherWorkspacesFeedback() {
        settledUnknown();
        var other = createWorkspace(
                "recheck-other", "Other workspace", "recheck-org", AccountType.ORG, persistUser("other-owner"));
        ensureAdminMembership(other);
        client.post()
                .uri("/workspaces/" + other.getWorkspaceSlug() + "/practices/reviews/feedback/" + feedbackId
                        + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(recheckAudit(workspace.getId())).isEmpty();
        assertThat(recheckAudit(other.getId())).isEmpty();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @Test
    @WithMentorUser
    void shouldRequireWorkspaceAdministrationToRecheck() {
        settledUnknown();
        ensureMembership(workspace, persistUser("mentor"), Membership.WorkspaceRole.MEMBER);
        client.post()
                .uri(route() + "/" + feedbackId + "/recheck")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(recheckAudit(workspace.getId())).isEmpty();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    private Feedback sibling(long developer, long item, FeedbackCopyState state) {
        var parent = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(review(item))
                .itemKind("scm.pull_request")
                .itemId(item)
                .developerId(developer)
                .destination(FeedbackDestination.ON_WORK)
                .state(state == FeedbackCopyState.POSTED ? FeedbackState.DELIVERED : FeedbackState.UNCONFIRMED)
                .body("Earlier advice on this work.")
                .createdAt(AT)
                .deliveredAt(state == FeedbackCopyState.POSTED ? AT : null)
                .build());
        summary(parent, state);
        return parent;
    }

    private UUID publicPiece(UUID review, String body, @Nullable String context) {
        return publicPiece(review, itemId, body, context);
    }

    private UUID publicPiece(UUID review, long item, String body, @Nullable String context) {
        Result support = supportIn(review, item);
        UUID id = FeedbackIds.onWork(workspace.getId(), review, developerId);
        UUID copy = FeedbackIds.copy(id, FeedbackCopyKind.SUMMARY, 0);
        var trace = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY,
                        0,
                        List.of(new FeedbackCompositionTrace.Support(support.getId(), null)))),
                List.of(),
                null,
                null,
                context);
        workflowStore.write(
                workspace.getId(),
                review,
                List.of(new FeedbackDraft(
                        id,
                        workspace.getId(),
                        review,
                        item,
                        developerId,
                        FeedbackDestination.ON_WORK,
                        FeedbackState.READY,
                        null,
                        body,
                        List.of(new FeedbackBasisInput(support.getId(), null, 0)),
                        List.of(new FeedbackCopyInput(
                                copy, FeedbackCopyKind.SUMMARY, 0, null, null, null, null, null, copy.toString())),
                        Map.of(),
                        trace,
                        null)));
        return id;
    }

    /** What a history read for {@code review} issues now. */
    private String contextFor(UUID review) {
        return contextFor(review, itemId);
    }

    private String contextFor(UUID review, long item) {
        return publication.issue(workspace.getId(), item, review, List.of(developerId));
    }

    private Optional<FeedbackStopReason> refusal(UUID review, String context) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(status -> publication.refusal(workspace.getId(), itemId, review, developerId, context)));
    }

    /** The check of a prepared on-work piece, against the context that its review's composition record retains. */
    private Optional<FeedbackStopReason> refusal(Feedback piece) {
        return Objects.requireNonNull(
                new TransactionTemplate(transactionManager).execute(status -> publication.refusal(piece)));
    }

    /** An on-work piece of {@code review} for which the review recorded no composition. */
    private Feedback unprepared(UUID review) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .reviewId(review)
                .itemKind("scm.pull_request")
                .itemId(itemId)
                .developerId(developerId)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.READY)
                .body("Name the missing failure case.")
                .createdAt(AT)
                .build();
    }

    private void withdraw(Feedback parent) {
        decide(parent, FeedbackDecisionAction.WITHDRAW, 60);
    }

    private void decide(Feedback parent, FeedbackDecisionAction action, long afterSeconds) {
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .action(action)
                .actorAccountId(developerId)
                .note("Changed after the history read.")
                .decidedAt(AT.plusSeconds(afterSeconds))
                .build());
    }

    private UUID review() {
        return review(itemId);
    }

    private UUID review(long item) {
        UUID review = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,"
                        + "audience) VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v1','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                review,
                workspace.getId(),
                item,
                item,
                workspace.getId(),
                Timestamp.from(AT),
                Timestamp.from(AT));
        return review;
    }

    private Result supportIn(UUID review, long item) {
        UUID ownReview = reviewId;
        long ownItem = itemId;
        reviewId = review;
        itemId = item;
        try {
            return negativeResult();
        } finally {
            reviewId = ownReview;
            itemId = ownItem;
        }
    }

    /** Another pull request in the workspace, with its own provider target, as the local mirror gives it. */
    private long otherItem() {
        long sourceId = 1000 + Math.abs(UUID.randomUUID().getLeastSignificantBits() % 100_000);
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',?,?)"
                        + " RETURNING id",
                Long.class,
                workspace.getId(),
                sourceId,
                Timestamp.from(AT)));
        workIs(item, "github:123#" + sourceId);
        return item;
    }

    private void settledSend(Feedback parent) {
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, stop_reason,
                  attempts, max_attempts, next_attempt_at, ended_at, created_at, updated_at, wanted, seen)
                VALUES (uuidv7(), ?, 'WORK_COMMENT', 'POST', ?, ?, 'v0:' || gen_random_uuid(), 'UNCERTAIN', 'WRITE_UNCONFIRMED', 8, 8, ?, ?, ?, ?, 'PRESENT', 'UNKNOWN')
                """,
                workspace.getId(),
                "feedback:" + parent.getId(),
                "feedback:" + parent.getId() + ":1:POST",
                Timestamp.from(AT),
                Timestamp.from(AT),
                Timestamp.from(AT),
                Timestamp.from(AT));
    }

    /** The fixture piece: its summary write started and its send settled at the readback limit; its note planned. */
    private void settledUnknown() {
        prepare(true);
        settledUnknownFromPrepared();
    }

    private void settledUnknownFromPrepared() {
        var owner = owner(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        var summary = children().getFirst();
        // A send fences its action together with its first copies, as FirstWrite does.
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fencePackage(
                                workspace.getId(), feedbackId, owner, List.of(summary.getId()), List.of())))
                .isTrue();
        finishSend(feedbackId, owner, true);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
    }

    /** A posted summary and a note whose write stayed unknown after the post settled its readbacks. */
    private void settledPartialPackage(FeedbackCopy summary, FeedbackCopy note) {
        var owner = owner(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(
                                workspace.getId(), feedbackId, owner, List.of(summary.getId()), List.of())))
                .isTrue();
        provider.physical.put(summary.getId(), current().getBody());
        transactions.receipt(
                workspace.getId(),
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.POSTED,
                        summary.getId().toString(),
                        "https://example.test/comments/" + summary.getId(),
                        true,
                        null)));
        assertThat(transactions.fencePackage(workspace.getId(), feedbackId, owner, List.of(note.getId()), List.of()))
                .isTrue();
        finishSend(feedbackId, owner, true);
        var post = sends.findById(feedbackId).orElseThrow();
        assertThat(post.getAction()).isEqualTo(FeedbackSendAction.POST);
        assertThat(post.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
    }

    /** The real gate refuses feedback on an incorrect basis; this stand-in refuses only the marked piece. */
    private void markedIncorrect() {
        doAnswer(call -> {
                    Feedback row = call.getArgument(0);
                    FeedbackCheckStage stage = call.getArgument(1);
                    return row.getId().equals(feedbackId)
                            ? new FeedbackCheck(
                                    stage,
                                    false,
                                    FeedbackStopReason.RESULT_MARKED_INCORRECT,
                                    Instant.now(),
                                    new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false))
                            : allowed(stage);
                })
                .when(gate)
                .evaluate(any(), any());
        marks.create(
                workspace.getId(),
                supportingResult.getId(),
                ResultMarkKind.INCORRECT,
                developerId,
                "The basis is wrong.");
    }

    private void settleRetraction() {
        for (int attempt = 0;
                attempt < 10 && sends.findById(feedbackId).orElseThrow().getState() != FeedbackSendState.DONE;
                attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
        var retraction = sends.findById(feedbackId).orElseThrow();
        assertThat(retraction.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(retraction.getState()).isEqualTo(FeedbackSendState.DONE);
    }

    private enum Correction {
        WITHDRAWAL,
        INCORRECT_MARK
    }

    /**
     * A started write that no readback could settle holds every newer write on its work until proof or reconciliation
     * (ADR 0151 decision 2): the piece stays queued and unsent, not withheld.
     */
    private void assertWaitsForProof(UUID piece) {
        assertThat(feedback.findById(piece).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        assertThat(sends.findById(piece).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), piece))
                .allSatisfy(copy -> assertThat(copy.getWriteStartedAt()).isNull());
    }

    private void assertWithheld(UUID piece, FeedbackStopReason reason) {
        var row = feedback.findById(piece).orElseThrow();
        assertThat(row.getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(row.getStopReason()).isEqualTo(reason);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), piece))
                .allSatisfy(copy -> assertThat(copy.getWriteStartedAt()).isNull());
    }

    /** Fences the piece's summary together with its action, as FirstWrite does. */
    private boolean fence(UUID piece) {
        var owner = owner(piece);
        return owner.fence()
                .beginWrite(() -> transactions.fence(
                        workspace.getId(),
                        piece,
                        owner,
                        List.of(FeedbackIds.copy(piece, FeedbackCopyKind.SUMMARY, 0)),
                        List.of()));
    }

    private static FeedbackCheck allowed(FeedbackCheckStage stage) {
        return new FeedbackCheck(
                stage,
                true,
                null,
                Instant.now(),
                new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false));
    }

    private String route() {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/reviews/feedback";
    }

    private List<Map<String, @Nullable Object>> recheckAudit(long workspace) {
        return jdbc.queryForList(
                "SELECT actor_account_id, entity_id, action, occurred_at, old_value, new_value FROM config_audit_event"
                        + " WHERE workspace_id=? AND entity_type='FEEDBACK_DELIVERY_RECHECK'",
                workspace);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Latch timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
