package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.delivery.spi.LiveHead;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.CopyCorrectionTransactions.CorrectionAdmission;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfResults;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO.Outcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.DeletedComments;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class FeedbackMarkRestorationIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    FeedbackOfResults feedbackOfResults;

    @Test
    void shouldShowTheCommentThatWasPostedAfterTheMarkWasRemoved() {
        var mark = mark(supportingResult.getId());
        prepare(false);
        long ws = workspace.getId();
        var ids = List.of(reviewId);
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(Objects.requireNonNull(
                                feedbackOfResults.afterReviews(ws, ids, false).get(reviewId))
                        .work())
                .isEqualTo(Outcome.NO_FEEDBACK);
        remove(mark);
        sender.send(ws, feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(Objects.requireNonNull(
                                feedbackOfResults.afterReviews(ws, ids, false).get(reviewId))
                        .work())
                .isEqualTo(Outcome.FEEDBACK);
    }

    @Autowired
    FeedbackMarkRecovery recovery;

    @Autowired
    FeedbackResponseService answers;

    @Autowired
    de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository feedbackResponses;

    @Autowired
    FeedbackReadService staff;

    @Autowired
    FeedbackCardService cards;

    @Autowired
    MeetingTransactions meetings;

    @Test
    void shouldPlanARefusedEditAgainWhenAMarkArrivesDuringTheWrite() {
        prepare(false);
        var tx = new TransactionTemplate(transactionManager);
        long ws = workspace.getId();
        UUID id = children().getFirst().getId();
        tx.executeWithoutResult(
                status -> assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), "comment", null))
                        .isOne());
        UUID markId = mark(supportingResult.getId());
        assertThat(children().getFirst().getWanted()).isEqualTo("GONE");
        tx.executeWithoutResult(
                status -> assertThat(copies.planRefused(ws, feedbackId, id)).isOne());
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        assertThat(children().getFirst().getStopReason()).isNull();
        remove(markId);
        assertThat(children().getFirst().getWanted()).isEqualTo("PRESENT");
    }

    @Test
    void shouldKeepTheMentorsWishSeparateFromADeveloperRemoval() {
        prepare(false);
        long ws = workspace.getId();
        UUID id = children().getFirst().getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            context.getBean(CommentWishes.class).selectCorrections(current(), true);
            assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), null, null))
                    .isOne();
            assertThat(copies.recordNotWritten(ws, feedbackId, id, "Not sent")).isOne();
            assertThat(copies.retryNotWritten(ws, feedbackId)).isOne();
        });
        assertThat(children().getFirst().getWanted()).isEqualTo("GONE");
    }

    @Test
    void shouldLockTheCopyBeforeWithholdingItsPlacement() throws Exception {
        prepare(false);
        long ws = workspace.getId();
        UUID id = children().getFirst().getId();
        var tx = new TransactionTemplate(transactionManager);
        var held = HeldTransaction.holdIn(
                tx,
                jdbc,
                () -> jdbc.queryForObject(
                        "SELECT id FROM feedback_copy WHERE workspace_id=? AND id=? FOR UPDATE", UUID.class, ws, id));
        var withholding = CompletableFuture.supplyAsync(
                () -> tx.execute(status -> copies.withholdCopy(ws, feedbackId, id, "ITEM_NOT_VISIBLE")));
        held.commitAfter(
                withholding,
                () -> assertThat(held.blockedStatements())
                        .anySatisfy(sql ->
                                assertThat(sql).containsIgnoringCase("select").containsIgnoringCase("feedback_copy")));
        assertThat(withholding.get(30, TimeUnit.SECONDS)).isOne();
        assertThat(children().getFirst().getWanted()).isEqualTo("PRESENT");
    }

    @Test
    void shouldEndAnInactiveSendEvenWhenAnObservedCommentNeedsRemoval() {
        prepare(false);
        long ws = workspace.getId();
        var copy = children().getFirst();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            copies.locate(copy, "comment", null, null, "marker", "key");
            context.getBean(CommentWishes.class).selectCorrections(current(), true);
            transactions.ended(ws, feedbackId, ActionState.CANCELLED, ActionStopReason.WORKSPACE_INACTIVE, false);
        });
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    private PersonDataCatalog.Store copyStore() {
        return context.getBean(PracticesPersonDataCatalog.class).contributors().stream()
                .filter(contributor -> contributor.store().equals("feedback_copy"))
                .findFirst()
                .map(PersonDataCatalog.Store.class::cast)
                .orElseThrow();
    }

    @ParameterizedTest
    @EnumSource(
            value = Failure.class,
            names = {"LIMITED", "BEFORE_CREATE"})
    @ExtendWith(OutputCaptureExtension.class)
    void shouldKeepCommentAddressesOutOfDiagnostics(Failure failure, CapturedOutput output) {
        prepare(false);
        long ws = workspace.getId();
        sender.send(ws, feedbackId);
        var posted = children().getFirst();
        String external = Objects.requireNonNull(posted.getExternalUrl());
        String edited = "https://example.test/owner-canary/private-repository/comments/7";
        jdbc.update(
                "UPDATE comment_placement SET edited_ref=external_ref,edited_url=? WHERE workspace_id=? AND copy_id=?",
                edited,
                ws,
                posted.getId());
        provider.updateFailure = failure;
        mark(supportingResult.getId());
        newSender().send(ws, feedbackId);
        var copy = children().getFirst();
        assertThat(copy.getEditedUrl()).isEqualTo(edited);
        assertThat(copy.getLastError()).isNotBlank().doesNotContain(external, edited);
        var pending = onAnotherReview(FeedbackState.UNCONFIRMED, FeedbackCopyState.WRITE_STARTED);
        String pendingUrl = "https://example.test/owner-canary/private-repository/comments/8";
        String priorUrl = "https://example.test/owner-canary/private-repository/comments/9";
        // An edited reference would settle the erasure. Addresses alone do not identify a confirmed edit.
        assertThat(jdbc.update(
                        "UPDATE comment_placement SET external_url=?, edited_url=? WHERE workspace_id=? AND owner_id=?",
                        pendingUrl,
                        priorUrl,
                        ws,
                        pending.getId()))
                .isOne();
        var person = new PersonScope(developerId, List.of(), List.of());
        var contributor = copyStore();
        var selection = contributor.select(person);
        var refusal = catchThrowableOfType(
                PersonDataCopyUnresolved.class, () -> contributor.prepareErasure(selection, person));
        assertThat(refusal)
                .hasMessageContaining(pending.getId().toString())
                .hasMessageNotContaining(external)
                .hasMessageNotContaining(edited)
                .hasMessageNotContaining(pendingUrl)
                .hasMessageNotContaining(priorUrl);
        assertThat(output.getAll()).doesNotContain(external, edited, pendingUrl, priorUrl);
        assertThat(readbackRegistry.getMeters())
                .isNotEmpty()
                .allSatisfy(meter ->
                        assertThat(meter.getId().toString()).doesNotContain(external, edited, pendingUrl, priorUrl));
    }

    @Test
    void shouldInlineReceiptReadsWhenLookingForANewerSummary() throws Exception {
        prepare(false);
        String query = FeedbackCopyRows.class
                .getDeclaredMethod("hasNewerSummaryReceipt", long.class, UUID.class, String.class)
                .getAnnotation(Query.class)
                .value();
        var plan = JdbcClient.create(jdbc)
                .sql("EXPLAIN (COSTS OFF) " + query)
                .param("workspaceId", workspace.getId())
                .param("feedbackId", feedbackId)
                .param("externalRef", "comment")
                .query(String.class)
                .list();
        assertThat(String.join("\n", plan))
                .contains("comment_placement")
                .doesNotContain("Function Scan", "comment_receipts");
    }

    @Test
    void shouldKeepFeedbackWithheldUntilEveryBasisResultIsUnmarked() {
        var other = negativeResult();
        var draft = draft(false);
        store.prepareAll(
                workspace.getId(),
                reviewId,
                List.of(new FeedbackDraft(
                        draft.id(),
                        draft.workspaceId(),
                        draft.reviewId(),
                        draft.itemId(),
                        draft.developerId(),
                        draft.destination(),
                        draft.state(),
                        draft.stopReason(),
                        draft.body(),
                        List.of(draft.basis().getFirst(), new FeedbackBasisInput(other.getId(), null, 1)),
                        draft.copies(),
                        draft.checks(),
                        null,
                        null)));
        UUID first = mark(supportingResult.getId()), second = mark(other.getId());
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        remove(first);
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(children().getFirst().getWriteStartedAt()).isNull();
        remove(second);
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(results.findById(supportingResult.getId()).orElseThrow().getEndedAt())
                .isNull();
    }

    @Test
    void shouldCommitMarkRemovalAndResumeWithheldDeliveryWhenTheWorkReturns() {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        workIs(itemId, null);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> remove(markId));

        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NOT NULL FROM result_mark WHERE workspace_id = ? AND id = ?",
                        Boolean.class,
                        workspaceId,
                        markId))
                .isTrue();
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        sender.send(workspaceId, feedbackId);
        assertThat(provider.summaryCreates).isZero();
        // A second mark that comes and goes during the wait changes nothing.
        remove(mark(supportingResult.getId()));
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);

        workIs(itemId, "github:123#31");
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        var resumed = sends.findById(feedbackId).orElseThrow();
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));
        assertThat(sends.findById(feedbackId)).contains(resumed);

        sender.send(workspaceId, feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /** The marks and another refusal can end in any order: private feedback is ready once its last mark is gone. */
    @ParameterizedTest
    @CsvSource({
        "PRACTICE_PAGE,0",
        "PRACTICE_PAGE,1",
        "PRACTICE_PAGE,2",
        "CONVERSATION,0",
        "CONVERSATION,1",
        "CONVERSATION,2"
    })
    void shouldRestorePrivateFeedbackWithItsLastMarkInEveryOrder(FeedbackDestination destination, int refusalEnds) {
        preparePrivate(destination);
        var other = negativeResult();
        bind(current(), other);
        UUID first = mark(supportingResult.getId());
        UUID second = mark(other.getId());
        gateAnswers(FeedbackStopReason.NO_AI);

        if (refusalEnds == 0) gateAnswers(null);
        remove(first);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        if (refusalEnds == 1) gateAnswers(null);
        remove(second);
        if (refusalEnds == 2) gateAnswers(null);

        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isNull();
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED));
        assertThat(sends.findById(feedbackId)).isEmpty();
    }

    /** An earlier release withdrew the feedback, and nobody can restore it any more. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackDestination.class,
            names = {"PRACTICE_PAGE", "CONVERSATION"})
    void shouldKeepWithdrawnPrivateFeedbackWithdrawnWhenItsMarkIsRemoved(FeedbackDestination destination) {
        preparePrivate(destination);
        UUID markId = mark(supportingResult.getId());
        withdraw();

        remove(markId);

        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
    }

    @Test
    void shouldPostNothingWhenTheWorkOfWithdrawnFeedbackCanBeReadAgain() {
        prepare(false);
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        workIs(itemId, null);
        remove(markId);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);

        withdraw();
        workIs(itemId, "github:123#31");
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));

        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        newSender().send(workspaceId, feedbackId);
        assertThat(provider.summaryCreates).isZero();
    }

    /** Newer feedback on the same work replaces feedback that waits, also when a mark of the older one is removed. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveTheLaneToNewerFeedbackWhenAMarkIsRemovedBeforeTheFirstSend(boolean allMarked) {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        long workspaceId = workspace.getId();
        UUID first = mark(supportingResult.getId());
        UUID second = allMarked ? mark(other.getId()) : null;
        UUID newer = queueNewer();

        remove(first);
        if (second != null) {
            // The summary and the second note rest on the result that is still marked.
            assertThat(List.of(children().get(0), children().get(2)))
                    .extracting(FeedbackCopy::getStopReason)
                    .containsOnly(FeedbackStopReason.RESULT_MARKED_INCORRECT);
            remove(second);
        }
        assertThat(sends.findById(newer).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        sender.send(workspaceId, feedbackId);
        newSender().send(workspaceId, newer);

        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isNull();
        });
        assertThat(feedback.findById(newer).orElseThrow().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldLeaveTheLaneToNewerFeedbackWhenOnlyTheMarkedNoteIsMissing() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);
        UUID newer = queueNewer();

        remove(markId);
        newSender().send(workspaceId, feedbackId);

        assertThat(sends.findById(newer).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(children().get(1).getStopReason()).isNull();
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldEndARestoredNoteWhenNewerFeedbackIsQueuedBeforeItsSend() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);
        remove(markId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.PLANNED);
        UUID newer = queueNewer();

        newSender().send(workspaceId, feedbackId);

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(sends.findById(newer).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
    }

    @Test
    void shouldRetractAMarkedSummaryWhenTheSendOfItsRestoredNoteIsOvertaken() {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);
        remove(markId);
        mark(other.getId());
        queueNewer();

        newSender().send(workspaceId, feedbackId);
        newSender().send(workspaceId, feedbackId);

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.RETRACTED, FeedbackCopyState.WITHHELD, FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldRestoreAPostedSummaryWhenTheSendOfItsRestoredNoteIsOvertaken() {
        provider.retraction = CopyUpdateKind.EDITED;
        Result other = negativeResult();
        prepareSeparateSupport(other);
        long workspaceId = workspace.getId();
        UUID first = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);
        UUID second = mark(other.getId());
        newSender().send(workspaceId, feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        remove(first);
        remove(second);
        queueNewer();

        newSender().send(workspaceId, feedbackId);
        newSender().send(workspaceId, feedbackId);

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD, FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldReplaceMarkedFeedbackWhenItsMarkIsRemovedDuringASupersededSend() {
        prepare(false);
        UUID markId = mark(supportingResult.getId());
        var owner = claimSend(feedbackId);
        UUID newer = queueNewer();

        remove(markId);
        finishSend(feedbackId, owner, false);

        assertThat(current().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(sends.findById(newer).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
    }

    /** The feedback of a newer review of the same work and person, whose send waits. */
    private UUID queueNewer() {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            var newer = onAnotherReview(FeedbackState.READY, FeedbackCopyState.PLANNED);
            sendQueue.queueBySeal(newer, Instant.now().plus(Duration.ofHours(2)));
            return newer.getId();
        }));
    }

    /** A mark says nothing about feedback that never was for its reader, so its removal does not show it. */
    @Test
    void shouldKeepTheReasonOfFeedbackThatWasWithheldBeforeTheMark() {
        var row = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.READY, null);
        feedbackId = row.getId();
        jdbc.update("UPDATE feedback SET state = 'WITHHELD', stop_reason = 'VOLUME_CAPPED' WHERE id = ?", feedbackId);
        bind(row, supportingResult);

        remove(mark(supportingResult.getId()));

        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.VOLUME_CAPPED);
    }

    /** Feedback in conversation has one copy, its place in a chat. Feedback on the practice page has none. */
    private void preparePrivate(FeedbackDestination destination) {
        var row = piece(destination, FeedbackState.READY, null);
        feedbackId = row.getId();
        bind(row, supportingResult);
        if (destination != FeedbackDestination.CONVERSATION) return;
        UUID copyId = FeedbackIds.copy(feedbackId, FeedbackCopyKind.CHAT_TURN, 0);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(workspace.getId())
                .feedbackId(feedbackId)
                .kind(FeedbackCopyKind.CHAT_TURN)
                .position(0)
                .state(FeedbackCopyState.PLANNED)
                .writeKey(copyId.toString())
                .createdAt(AT)
                .build());
    }

    private void gateAnswers(@Nullable FeedbackStopReason refusal) {
        // The stub that is replaced answers from its arguments, so it must not run here.
        doAnswer(call -> new FeedbackCheck(
                        call.getArgument(1),
                        refusal == null,
                        refusal,
                        Instant.now(),
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, refusal == null, true, false)))
                .when(gate)
                .evaluate(any(), any());
    }

    @Test
    void shouldResumeAWithheldSiblingWithoutPostingTheConfirmedSummaryAgain() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);

        workIs(itemId, null);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> remove(markId));
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);

        workIs(itemId, "github:123#31");
        recovery.reconsiderWorkspace(WorkspaceContext.fromWorkspace(workspace, null, null));
        newSender().send(workspaceId, feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(2);
    }

    @Test
    void shouldKeepAStoredRejectionWhenTheMarkIsRemoved() {
        prepare(false);
        // An admin rejected the draft before Approve first ended: no request records a rejection now.
        jdbc.update("UPDATE feedback SET state = 'REJECTED' WHERE id = ?", feedbackId);
        UUID id = mark(supportingResult.getId());
        remove(id);
        assertThat(current().getState()).isEqualTo(FeedbackState.REJECTED);
    }

    @Test
    void shouldRestoreTheSameConfirmedSummaryAfterAMarkWithoutAnotherPost() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var copy = children().getFirst();
        UUID id = mark(supportingResult.getId());
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        remove(id);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(2);
        assertThat(children().getFirst().getExternalRef()).isEqualTo(copy.getExternalRef());
        assertThat(current().getDeliveredAt()).isNotNull();
    }

    @Test
    void shouldWriteARetractedNoteBackIntoTheSameProviderNote() {
        provider.retraction = CopyUpdateKind.EDITED;
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        var original = children().get(1);
        UUID id = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        remove(id);
        newSender().send(workspace.getId(), feedbackId);
        var restored = children().get(1);
        assertThat(restored.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(restored.getLastError()).isNull();
        assertThat(restored.getExternalRef()).isEqualTo(original.getExternalRef());
        assertThat(restored.getPostedAt()).isEqualTo(original.getPostedAt());
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldLeaveANoteRetractedWithItsReasonWhenTheProviderNoLongerHasIt() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        UUID id = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        remove(id);
        newSender().send(workspace.getId(), feedbackId);
        var gone = children().get(1);
        assertThat(gone.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(gone.getLastError()).isEqualTo("The provider copy no longer exists, so it stays retracted.");
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldWithdrawAndRestoreOnlyTheCopiesThatRestOnTheMarkedResult() {
        provider.retraction = CopyUpdateKind.EDITED;
        Result other = negativeResult();
        prepareSeparateSupport(other);
        sender.send(workspace.getId(), feedbackId);
        var posted = children();
        UUID marked = posted.get(1).getId();

        UUID id = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.retracted).containsExactly(marked);
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED, FeedbackCopyState.POSTED);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);

        remove(id);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.restored).containsExactly(marked);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(2);
    }

    /** The same send tries again. Nobody has to press anything for a comment whose removal got no answer. */
    @Test
    void shouldTakeTheCommentsOfAMarkedResultBackWhenTheProviderAnswersOnlyTheSecondTime() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        provider.updateFailure = Failure.LIMITED;
        provider.retraction = CopyUpdateKind.TRANSIENT;

        mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.physical.values())
                .doesNotContain("This feedback was withdrawn.")
                .hasSize(2);

        provider.updateFailure = Failure.NONE;
        provider.retraction = CopyUpdateKind.GONE;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
        assertThat(provider.physical.values()).containsExactly("This feedback was withdrawn.");
    }

    @Test
    void shouldKeepACopyWithdrawnUntilTheLastMarkOnItsSupportIsRemoved() {
        provider.retraction = CopyUpdateKind.EDITED;
        Result other = negativeResult();
        prepare(supportOf(List.of(other), List.of(supportingResult, other), List.of(other)), other);
        sender.send(workspace.getId(), feedbackId);
        UUID note = children().get(1).getId();
        UUID first = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        remove(first);
        UUID second = mark(other.getId());
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.restored).doesNotContain(note);
        remove(second);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
    }

    @Test
    void shouldHoldBackOnlyTheUnsentCopyThatRestsOnTheMarkedResult() {
        Result other = negativeResult();
        prepareSeparateSupport(other);

        UUID id = mark(supportingResult.getId());
        sender.send(workspace.getId(), feedbackId);

        var sent = children();
        assertThat(sent)
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD, FeedbackCopyState.POSTED);
        assertThat(sent.get(1).getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);

        remove(id);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.noteCreates).isEqualTo(2);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    /** The first send of a restored copy is the send that it had without the mark. */
    @Test
    void shouldPostACopyWithTheOthersWhenItsMarkIsGoneBeforeTheFirstSend() {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        long workspaceId = workspace.getId();
        var deadline = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MILLIS);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> sendQueue.queueBySeal(current(), deadline));
        UUID first = mark(supportingResult.getId());
        UUID second = mark(other.getId());

        remove(first);
        remove(second);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.PLANNED);
        assertOneGeneration();
        assertThat(sends.findById(feedbackId).orElseThrow().getExpiresAt()).isEqualTo(deadline);
        sender.send(workspaceId, feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(2);
    }

    /** The send that has the restored copies takes the place of a send that waits, or follows a send that runs. */
    @ParameterizedTest(name = "every copy marked: {0}, send first: {1}")
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void shouldPostEveryCopyOnceWhenAMarkIsRemovedBesideTheStartOfTheSend(boolean allMarked, boolean sendFirst) {
        if (allMarked) prepare(true);
        else prepareSeparateSupport(negativeResult());
        UUID markId = mark(supportingResult.getId());
        var start = startOfTheSend();
        Tx<Boolean> removal = Tx.stopping(
                () -> {
                    new TransactionTemplate(transactionManager).executeWithoutResult(status -> remove(markId));
                    return true;
                },
                "AS \"rereading\"");

        boolean waited;
        Optional<Function<ActionAdapter, ActionResult>> started;
        if (sendFirst) {
            var met = meetings.meet(start, removal);
            waited = met.secondWaited();
            started = met.first();
        } else {
            var met = meetings.meet(removal, start);
            waited = met.secondWaited();
            started = met.second();
        }

        assertThat(waited).isTrue();
        assertThat(started.isPresent()).as("the send started").isEqualTo(sendFirst);
        started.ifPresent(attempt -> assertThat(attempt.apply(sender.adapter())).isNotNull());
        sendUntilItEnds();
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(allMarked ? 1 : 2);
    }

    @ParameterizedTest(name = "send first: {0}")
    @ValueSource(booleans = {true, false})
    void shouldRefuseANewSendWhileOneRunsAndReplaceOneThatWaits(boolean sendFirst) {
        prepare(false);
        var start = startOfTheSend();
        Tx<Boolean> request = Tx.stopping(
                () -> {
                    try {
                        new TransactionTemplate(transactionManager)
                                .executeWithoutResult(status -> sendQueue.queue(
                                        store.lock(workspace.getId(), feedbackId),
                                        FeedbackSendAction.POST,
                                        FeedbackSendState.PENDING));
                        return true;
                    } catch (ResponseStatusException refused) {
                        return false;
                    }
                },
                "AS \"rereading\"");

        boolean queued;
        Optional<Function<ActionAdapter, ActionResult>> started;
        if (sendFirst) {
            var met = meetings.meet(start, request);
            started = met.first();
            queued = met.second();
        } else {
            var met = meetings.meet(request, start);
            queued = met.first();
            started = met.second();
        }

        assertThat(started.isPresent()).as("the send started").isEqualTo(sendFirst);
        assertThat(queued).as("the new send").isEqualTo(!sendFirst);
        started.ifPresent(attempt -> assertThat(attempt.apply(sender.adapter())).isNotNull());
        sendUntilItEnds();
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    /** The executor claims the send that waits. The claim stops before its commit. */
    private Tx<Optional<Function<ActionAdapter, ActionResult>>> startOfTheSend() {
        due();
        UUID id = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND lane_key = ? AND state = 'ADMITTED'",
                UUID.class,
                workspace.getId(),
                executionLane(feedbackId)));
        return Tx.stopping(() -> ActionTestSupport.claim(context, executor, id), "UPDATE agent_action candidate");
    }

    @Test
    void shouldKeepTheDeadlineOfTheSendThatWaitsWhenAMarkIsRemoved() {
        prepareSeparateSupport(negativeResult());
        var deadline = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MILLIS);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> sendQueue.queueBySeal(current(), deadline));

        remove(mark(supportingResult.getId()));

        assertThat(sends.findById(feedbackId).orElseThrow().getExpiresAt()).isEqualTo(deadline);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.PLANNED);
    }

    @Test
    void shouldPostOnlyTheMissingNoteWhenItsMarkIsRemovedDuringTheSend() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        provider.duringWrite = () -> remove(markId);

        sender.send(workspaceId, feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);

        newSender().send(workspaceId, feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(2);
        assertThat(provider.updates).isZero();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    /** The send no longer posts what it did not plan, so a copy that is restored now would end as failed. */
    @Test
    void shouldLeaveANoteToTheEndOfTheSendThatPostedItsSummary() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        var owner = claimSend(feedbackId);
        var copyIds = children().stream()
                .filter(copy -> copy.getState() == FeedbackCopyState.PLANNED)
                .map(FeedbackCopy::getId)
                .toList();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(workspaceId, feedbackId, owner, copyIds, List.of())))
                .isTrue();
        transactions.receipt(
                workspaceId,
                feedbackId,
                owner,
                copyIds.stream()
                        .map(id -> new CopyReceipt(
                                id, CopyDisposition.POSTED, id.toString(), "https://example.test/" + id, true, null))
                        .toList());

        remove(markId);
        finishSend(feedbackId, owner, false);
        newSender().send(workspaceId, feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldGiveEveryCopyTheReasonOfTheInactiveWorkspaceWhenTheMarkIsRemovedDuringTheSend() {
        prepareSeparateSupport(negativeResult());
        UUID markId = mark(supportingResult.getId());
        var owner = claimSend(feedbackId);

        remove(markId);
        ActionTestSupport.record(context, owner, new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE));

        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
        });
    }

    @Test
    void shouldPostAWholePieceWhenItsMarkComesAndGoesDuringTheSend() {
        prepare(false);
        var owner = claimSend(feedbackId);

        remove(mark(supportingResult.getId()));
        finishSend(feedbackId, owner, false);

        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"NO_AI", "EVIDENCE_NOT_PERMITTED", "INSTANCE_SILENCED", "WORKSPACE_DISABLED"})
    void shouldRecordWhyAMissingNoteIsNotPostedWhenItsMarkIsRemoved(FeedbackStopReason refusal) {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);

        gateAnswers(refusal);
        remove(markId);
        gateAnswers(null);
        newSender().send(workspaceId, feedbackId);

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD, FeedbackCopyState.POSTED);
        assertThat(children().get(1).getStopReason()).isEqualTo(refusal);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldNotPostAMissingNoteOnAnotherHead() {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        sender.send(workspaceId, feedbackId);

        remove(markId);
        provider.head = LiveHead.MOVED;
        newSender().send(workspaceId, feedbackId);

        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(children().get(1).getStopReason()).isEqualTo(FeedbackStopReason.WORK_CHANGED);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldGiveARestoredCopyTheReasonOfTheOthers(boolean summaryMarked) {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        long workspaceId = workspace.getId();
        UUID markId = mark(summaryMarked ? other.getId() : supportingResult.getId());
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        store.withhold(store.lock(workspaceId, feedbackId), FeedbackStopReason.DEADLINE_PASSED));
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);

        remove(markId);

        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldPostARestoredCopyWithTheRetryOfTheOthers(boolean removedBeforeTheRetry) {
        prepareSeparateSupport(negativeResult());
        long workspaceId = workspace.getId();
        UUID markId = mark(supportingResult.getId());
        provider.summaryFailure = Failure.NOT_SENT;
        sender.send(workspaceId, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        provider.summaryFailure = Failure.NONE;

        if (removedBeforeTheRetry) remove(markId);
        store.retry(workspaceId, feedbackId, developerId);
        if (!removedBeforeTheRetry) remove(markId);

        assertOneGeneration();
        newSender().send(workspaceId, feedbackId);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(2);
    }

    /** A copy with the marker of an earlier send, or without one, cannot be found again by a restore check. */
    private void assertOneGeneration() {
        assertThat(children().stream()
                        .map(copy -> DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                                .orElseThrow()
                                .gen())
                        .distinct())
                .hasSize(1);
    }

    /** A refusal that passes between two removals leaves no copy behind. */
    @Test
    void shouldRestoreEveryUnsentCopyWithTheLastRemovedMark() {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        UUID first = mark(supportingResult.getId());
        UUID second = mark(other.getId());

        gateAnswers(FeedbackStopReason.UNCORROBORATED);
        remove(first);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);

        gateAnswers(null);
        remove(second);

        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.PLANNED);
    }

    @Test
    void shouldRestoreAnAuthorizedRetryAfterAnIncorrectMarkIsRemoved() {
        prepare(false);
        provider.summaryFailure = Failure.NOT_TAKEN;
        sender.send(workspace.getId(), feedbackId);
        provider.summaryFailure = Failure.NONE;
        store.retry(workspace.getId(), feedbackId, developerId);
        UUID id = mark(supportingResult.getId());
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        remove(id);
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.PLANNED);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(provider.physical).containsOnlyKeys(children().getFirst().getId());
    }

    /** The previous release let an admin retry a note that no read found, and a mark then withheld that retry. */
    @Test
    void shouldRestoreOnlyThePostedCopyBesideANoteThatNoReadFound() {
        prepare(true);
        provider.noteFailure = Failure.BEFORE_CREATE;
        sender.send(workspace.getId(), feedbackId);
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        provider.noteFailure = Failure.NONE;
        retryAsThePreviousReleaseDid();
        UUID id = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.RETRACTED, FeedbackCopyState.WITHHELD);

        remove(id);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    /** The card on the practice page about {@code support}, which the same review also posted on the work. */
    private UUID card(Result support) {
        var page = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT);
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(page.getId(), support.getId(), null))
                .workspaceId(workspace.getId())
                .feedbackId(page.getId())
                .resultId(support.getId())
                .developerId(developerId)
                .ordinal(0)
                .build());
        return page.getId();
    }

    private void disagree(UUID card, boolean removeComment) {
        asDeveloper(() -> {
            var scope = WorkspaceContext.fromWorkspace(workspace, null, null);
            answers.answer(scope, card, FeedbackResolution.DISAGREE, null);
            if (removeComment) answers.removeComment(scope, card);
        });
    }

    private void undo(UUID card) {
        asDeveloper(() -> {
            var answer = feedbackResponses.findCurrent(workspace.getId(), card).orElseThrow();
            answers.undo(
                    WorkspaceContext.fromWorkspace(workspace, null, null),
                    card,
                    Objects.requireNonNull(answer.getAnswerId()));
        });
    }

    private void asDeveloper(Runnable answer) {
        var before = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Long.toString(developerId), new String[0], "mock-jwt-token-for-admin-user"));
        try {
            answer.run();
        } finally {
            SecurityContextHolder.setContext(before);
        }
    }

    private List<@Nullable String> judgements() {
        return jdbc.queryForList("""
                SELECT to_jsonb(r)::text FROM result r WHERE workspace_id = ?
                UNION ALL SELECT to_jsonb(p)::text FROM problem p WHERE workspace_id = ?
                UNION ALL SELECT to_jsonb(b)::text FROM text_source b WHERE workspace_id = ?
                ORDER BY 1
                """, String.class, workspace.getId(), workspace.getId(), workspace.getId());
    }

    @Test
    void shouldDeleteTheCommentsOfAPointOnceAndNeverPutThemBack() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        var ids = children().stream().map(FeedbackCopy::getId).toList();
        UUID card = card(supportingResult);
        var before = judgements();

        disagree(card, true);
        disagree(card, true);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).containsExactlyElementsOf(ids);
        assertThat(provider.physical).isEmpty();
        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
        assertThat(judgements()).isEqualTo(before);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_decision WHERE workspace_id = ?",
                        Integer.class,
                        workspace.getId()))
                .isZero();
        assertThat(mapper.writeValueAsString(staff.detail(workspace.getId(), feedbackId)))
                .doesNotContainIgnoringCase("disagree")
                .doesNotContainIgnoringCase("removal");

        undo(card);
        remove(mark(supportingResult.getId()));
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
        assertThat(provider.restored).isEmpty();
        assertThat(provider.updates).isZero();
        assertThat(provider.deleted).hasSize(2);
        assertThat(provider.physical).isEmpty();
    }

    /** A card that shows none of the words answers the feedback on the work, which links to all of its comments. */
    @Test
    void shouldDeleteEachCommentOfTheFeedbackOnTheWorkThatTheDeveloperDisagreesWith() {
        prepareSeparateSupport(negativeResult());
        sender.send(workspace.getId(), feedbackId);
        var ids = children().stream().map(FeedbackCopy::getId).toList();

        disagree(feedbackId, true);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(provider.physical).isEmpty();
    }

    @Test
    void shouldLeaveTheCommentsWhenTheDeveloperOnlyDisagrees() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);

        disagree(card(supportingResult), false);

        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getRemovalAskedAt()).isNull();
        });
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    /** The summary is about both points, so it goes. The note about the other point stays. */
    @Test
    void shouldDeleteAWholeCommentAboutTwoPointsAndLeaveTheCommentsOfTheOther() {
        Result other = negativeResult();
        prepare(supportOf(List.of(other, supportingResult), List.of(supportingResult), List.of(other)), other);
        sender.send(workspace.getId(), feedbackId);
        var posted = children();

        disagree(card(supportingResult), true);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted)
                .containsExactly(posted.get(0).getId(), posted.get(1).getId());
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.RETRACTED, FeedbackCopyState.RETRACTED, FeedbackCopyState.POSTED);
    }

    @Test
    void shouldDeleteACommentThatArrivesAfterTheRequest() {
        prepare(false);
        UUID card = card(supportingResult);
        provider.duringWrite = () -> disagree(card, true);

        sender.send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldDeleteACommentWhoseWriteLostItsAnswer() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);

        disagree(card(supportingResult), true);
        due();
        newSender().send(workspace.getId(), feedbackId);
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldNeverSendAPlannedCommentThatTheDeveloperAskedToRemove() {
        prepare(false);
        UUID id = mark(supportingResult.getId());
        disagree(card(supportingResult), true);
        remove(id);
        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.REACTED_DISAGREE);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WITHHELD);
    }

    @Test
    void shouldPostTheOtherNoteWhenOneIsRemovedBeforeTheSend() {
        Result other = negativeResult();
        prepareSeparateSupport(other);

        disagree(card(supportingResult), true);
        sender.send(workspace.getId(), feedbackId);

        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD, FeedbackCopyState.POSTED);
        assertThat(provider.noteCreates).isEqualTo(1);
    }

    @Test
    void shouldKeepTheRemovalOpenUntilTheProviderConfirmsIt() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        provider.deletion = CopyUpdateKind.TRANSIENT;

        disagree(card(supportingResult), true);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);

        provider.deletion = CopyUpdateKind.GONE;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.physical).isEmpty();
    }

    /** The provider keeps the text of a submitted review, so only its words can go. */
    @Test
    void shouldReplaceTheWordsOfACommentThatTheProviderCannotDelete() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        provider.deletion = CopyUpdateKind.UNSUPPORTED;

        disagree(card(supportingResult), true);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.physical.values())
                .singleElement()
                .asString()
                .doesNotContain(Objects.requireNonNull(current().getBody()));
    }

    @Test
    void shouldDeleteACommentThatAMarkOnlyEdited() {
        provider.retraction = CopyUpdateKind.EDITED;
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID id = mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical).isNotEmpty();

        disagree(card(supportingResult), true);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.physical).isEmpty();

        remove(id);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(provider.restored).isEmpty();
    }

    /** The card also rests on a result of earlier work, as a card on the practice page does. */
    @Test
    void shouldLeaveTheCommentsOnOtherWorkThatTheCardAlsoRestsOn() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        long work = itemId;
        UUID review = reviewId;
        Result elsewhere = laterResult(supportingResult, ResultOutcome.NOT_MET, AT);
        var there = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        bind(there, elsewhere);
        var comment = summary(there, FeedbackCopyState.POSTED);
        itemId = work;
        reviewId = review;
        UUID card = card(supportingResult);
        bind(feedback.findById(card).orElseThrow(), elsewhere);

        disagree(card, true);

        assertThat(children().getFirst().getRemovalAskedAt()).isNotNull();
        assertThat(copies.findById(comment.getId()).orElseThrow().getRemovalAskedAt())
                .isNull();
    }

    /** Another point of the same review has a card with the same copy, but its removal would remove nothing. */
    @Test
    void shouldOfferTheRemovalOnlyOnACardWhoseCommentItCanRemove() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID about = card(supportingResult);
        UUID another = card(negativeResult());

        assertThat(copyOf(about)).isEqualTo(new FeedbackCopySummaryDTO(FeedbackCardCopyState.POSTED, null, true));
        assertThat(copyOf(another)).isEqualTo(new FeedbackCopySummaryDTO(FeedbackCardCopyState.POSTED, null, false));

        disagree(about, true);
        assertThat(copyOf(about).removable()).isTrue();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(copyOf(about)).isEqualTo(new FeedbackCopySummaryDTO(FeedbackCardCopyState.REMOVED, null, false));
    }

    private FeedbackCopySummaryDTO copyOf(UUID card) {
        return Objects.requireNonNull(cards.copies(workspace.getId(), developerId, List.of(card), false)
                .summaries()
                .get(card));
    }

    /** The words can be back after a restore that lost its answer. The next edit fails while the developer asks. */
    @Test
    void shouldDeleteARetractedCommentWhoseRemovalIsAskedWhileAnEditOfItFails() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        mark(supportingResult.getId());
        newSender().send(workspace.getId(), feedbackId);
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET readback = 'TRANSIENT' WHERE owner_id = ?", feedbackId);
        sendQueue.queue(current(), FeedbackSendAction.RETRACT, FeedbackSendState.PENDING);
        provider.otherAccount = true;
        provider.duringWrite = () -> disagree(card, true);
        newSender().send(workspace.getId(), feedbackId);
        provider.otherAccount = false;
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
    }

    /** The provider refuses the edit for a mark while the developer asks for the removal. The refusal ended only the edit. */
    @Test
    void shouldDeleteACommentWhoseRemovalIsAskedWhileAnEditOfItFails() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        mark(supportingResult.getId());
        provider.otherAccount = true;
        provider.duringWrite = () -> disagree(card, true);
        newSender().send(workspace.getId(), feedbackId);
        provider.otherAccount = false;
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    /** A later correction of the same feedback fails. It says nothing about the comment that is gone. */
    @Test
    void shouldKeepAConfirmedRemovalWhenAnotherCorrectionFails() {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        sender.send(workspace.getId(), feedbackId);
        disagree(card(supportingResult), true);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.RETRACTED);

        mark(other.getId());
        provider.updateFailure = Failure.BEFORE_CREATE;
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
        assertThat(children().get(1).getReadback()).isNull();
        assertThat(children().get(1).getLastError()).isNull();
    }

    /** Staff read the error of a correction. One on a note that nobody asked to remove would say that a removal runs. */
    @Test
    void shouldRecordAFailedRemovalOnlyOnTheCommentThatItIsAbout() {
        prepareSeparateSupport(negativeResult());
        sender.send(workspace.getId(), feedbackId);
        disagree(card(supportingResult), true);
        provider.duringWrite = () -> {
            throw new IllegalStateException("The deletion lost its answer.");
        };

        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).isEmpty();
        assertThat(children()).extracting(copy -> copy.getLastError() != null).containsExactly(false, true, false);
        assertThat(children())
                .extracting(copy -> copy.getReadback() == FeedbackCopyReadback.TRANSIENT)
                .containsExactly(false, true, false);
    }

    /** The edit can have reached the comment although its mark is gone, so staff still read that it failed. */
    @Test
    void shouldRecordAFailedEditWhoseMarkWasRemovedMeanwhile() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID mark = mark(supportingResult.getId());
        provider.duringWrite = () -> {
            remove(mark);
            throw new IllegalStateException("The edit lost its answer.");
        };

        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getLastError()).isNotNull();
    }

    /** The provider kept the comment for good, except from another account: the one that wrote it can be used again. */
    @Test
    void shouldNotOfferARemovalAgainThatEndedForGood() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        disagree(card, true);
        provider.otherAccount = true;
        newSender().send(workspace.getId(), feedbackId);
        assertThat(copyOf(card).removable()).isTrue();

        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET stop_reason = NULL WHERE owner_id = ?", feedbackId);

        assertThat(copyOf(card).removable()).isFalse();
    }

    /** A blocked account allows no write, so the removal ends without success, and no send follows it. */
    @Test
    void shouldQueueNoFurtherSendWhenTheAccountOfTheDeveloperIsBlocked() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        disagree(card(supportingResult), true);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developerId);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE workspace_id = ? AND operation = 'RETRACT'",
                workspace.getId());

        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).isEmpty();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndRemovalAfterARefusedRestore(boolean unavailable) {
        prepare(false);
        long ws = workspace.getId();
        sender.send(ws, feedbackId);
        UUID card = card(supportingResult);
        mark(supportingResult.getId());
        newSender().send(ws, feedbackId);
        var id = children().getFirst().getId();
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> copies.refuseRestore(ws, feedbackId, id, "NO_AI"));
        assertThat(children().getFirst().getStopReason()).isEqualTo(FeedbackStopReason.NO_AI);
        disagree(card, true);
        if (unavailable) {
            jdbc.update(
                    "UPDATE agent_action SET attempts=max_attempts-1 WHERE workspace_id=? AND operation='RETRACT' AND state='ADMITTED'",
                    ws);
            newSenderWithoutTarget().send(ws, feedbackId);
        } else newSender().send(ws, feedbackId);
        var copy = children().getFirst();
        assertThat(copy.getStopReason()).isNull();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        if (unavailable) {
            assertThat(copy.getLastError()).isNotBlank();
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
        } else {
            assertThat(provider.deleted).containsExactly(id);
            assertThat(copy.getLastError()).isNull();
            var person = new PersonScope(developerId, List.of(), List.of());
            var contributor = copyStore();
            assertThat(contributor.export(contributor.select(person), person))
                    .filteredOn(row -> row.path("id").asString().equals(id.toString()))
                    .singleElement()
                    .satisfies(
                            row -> assertThat(row.path("stop_reason").isNull()).isTrue());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldClearARefusedRestoreWhenRemovalIsOwedOrConfirmed(boolean confirmed) {
        long ws = workspace.getId();
        feedbackId = onAnotherReview(FeedbackState.DELIVERED, FeedbackCopyState.RETRACTED)
                .getId();
        var id = children().getFirst().getId();
        assertThat(context.getBean(CommentWishes.class).askRemoval(current(), List.of(id)))
                .isOne();
        copies.refuseRestore(ws, feedbackId, id, "NO_AI");
        assertThat(children().getFirst().getStopReason()).isEqualTo(FeedbackStopReason.NO_AI);

        int changed = confirmed
                ? copies.confirmCorrection(ws, feedbackId, id, "RETRACTED")
                : copies.oweRemoval(ws, feedbackId, id);
        assertThat(changed).isOne();
        var copy = children().getFirst();
        assertThat(copy.getStopReason()).isNull();
        assertThat(copy.getSeen()).isEqualTo(confirmed ? "GONE" : "UNKNOWN");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldQueueOneRetractionWhenASendEndsWithAnObservedCommentAwaitingRemoval(boolean failed) {
        prepare(false);
        long ws = workspace.getId();
        var copy = children().getFirst();
        var tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> copies.locate(copy, "comment", null, null, "marker", "key"));
        var attempt = claimSend(feedbackId);
        disagree(card(supportingResult), true);
        assertThat(children().getFirst().needsRemoval()).isTrue();
        if (failed) ActionTestSupport.record(context, attempt, new ActionResult.Failed(ActionStopReason.REJECTED));
        else finishSend(feedbackId, attempt, false);
        assertThat(jdbc.queryForObject("SELECT state FROM agent_action WHERE id=?", String.class, attempt.id()))
                .isEqualTo(failed ? "FAILED" : "DONE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id=? AND operation='RETRACT' AND state='ADMITTED'",
                        Long.class,
                        ws))
                .isOne();
        newSender().send(ws, feedbackId);
        assertThat(provider.deleted).containsExactly(copy.getId());
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPreventAWriteOrRetryAfterADeveloperAskedForRemoval(boolean retry) {
        prepare(false);
        long ws = workspace.getId();
        UUID id = children().getFirst().getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (retry) {
                assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), null, null))
                        .isOne();
                assertThat(copies.recordNotWritten(ws, feedbackId, id, "Not sent"))
                        .isOne();
            }
            jdbc.update(
                    "UPDATE feedback_copy SET removal_asked_at=clock_timestamp() WHERE workspace_id=? AND id=?",
                    ws,
                    id);
            if (retry) assertThat(copies.retryNotWritten(ws, feedbackId)).isZero();
            else
                assertThat(copies.beginWrite(ws, feedbackId, id, Instant.now(), null, null))
                        .isZero();
        });
    }

    @Test
    void shouldKeepTheRemovalErrorWhenTheMarkStillApplies() {
        prepare(false);
        long ws = workspace.getId();
        var copy = children().getFirst();
        copies.locate(copy, "comment", null, null, Objects.requireNonNull(copy.getWriteMarker()), "key");
        assertThat(copies.failUnstarted(ws, feedbackId, false)).isOne();
        assertThat(children().getFirst().getLastError()).isNotBlank();
        mark(supportingResult.getId());
        assertThat(children().getFirst().needsRemoval()).isTrue();
        assertThat(children().getFirst().getLastError()).isNull();

        newSender().send(ws, feedbackId);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        jdbc.update("UPDATE agent_action SET attempts=max_attempts-1 WHERE workspace_id=? AND operation='RETRACT'", ws);
        newSenderWithoutTarget().send(ws, feedbackId);
        context.getBean(CommentWishes.class).selectCorrections(current(), false);
        assertThat(children().getFirst().getLastError()).isNotBlank();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    /** Without an error on the comment, the end of the send would queue the same removal again. */
    @Test
    void shouldQueueNoFurtherSendWhenTheWorkCannotBeReached() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        disagree(card(supportingResult), true);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE workspace_id = ? AND operation = 'RETRACT'",
                workspace.getId());

        newSenderWithoutTarget().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getLastError()).isNotNull();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    /** One result can have two problems, each in its own note. */
    @Test
    void shouldLeaveTheNoteAboutAnotherProblemOfTheSameResult() {
        UUID problem = problems.findAll().stream()
                .filter(row -> row.getResultId().equals(supportingResult.getId()))
                .findFirst()
                .orElseThrow()
                .getId();
        UUID other = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p)
                  || jsonb_build_object('id', gen_random_uuid()::text, 'position', 1, 'key', NULL))).*
                FROM problem p WHERE p.id = ? RETURNING id
                """, UUID.class, problem));
        prepare(
                new FeedbackCompositionTrace(
                        List.of(
                                problemSupport(FeedbackCopyKind.SUMMARY, 0, other),
                                problemSupport(FeedbackCopyKind.LINE_NOTE, 1, problem),
                                problemSupport(FeedbackCopyKind.LINE_NOTE, 2, other)),
                        List.of(),
                        null,
                        null),
                negativeResult());
        UUID card = card(supportingResult);
        jdbc.update("UPDATE text_source SET problem_id = ? WHERE feedback_id = ?", problem, card);

        disagree(card, true);

        assertThat(children())
                .extracting(copy -> copy.getRemovalAskedAt() != null)
                .containsExactly(false, true, false);
    }

    private FeedbackCompositionTrace.CopySupport problemSupport(FeedbackCopyKind kind, int position, UUID problem) {
        return new FeedbackCompositionTrace.CopySupport(
                kind, position, List.of(new FeedbackCompositionTrace.Support(supportingResult.getId(), problem)));
    }

    @Test
    void shouldTryAFailedRemovalAgainWhenTheDeveloperAsksAgain() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        provider.deletion = CopyUpdateKind.TRANSIENT;
        disagree(card, true);
        jdbc.update(
                "UPDATE agent_action SET attempts = max_attempts - 1 WHERE workspace_id = ? AND operation = 'RETRACT'",
                workspace.getId());
        newSender().send(workspace.getId(), feedbackId);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);

        provider.deletion = CopyUpdateKind.GONE;
        disagree(card, true);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    /** The mark already chose to edit the comment when the developer asks to remove it. */
    @Test
    void shouldDeleteACommentWhoseRemovalIsAskedWhileAMarkEditsIt() {
        provider.retraction = CopyUpdateKind.EDITED;
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        mark(supportingResult.getId());
        provider.duringWrite = () -> disagree(card, true);

        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.deleted).isEmpty();
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.deleted).hasSize(1);
        assertThat(provider.physical).isEmpty();
    }

    /** One comment is on the work, and the write of the next one lost its answer. The removal waits for that proof. */
    @Test
    void shouldReadBackALostWriteBeforeItRemovesTheOtherComments() {
        prepare(true);
        provider.noteFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.WRITE_STARTED);

        disagree(card(supportingResult), true);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        due();
        newSender().send(workspace.getId(), feedbackId);
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).isEmpty();
    }

    /** Sends until the correction gives up, or the provider refuses it for good. */
    private void sendUntilItEnds() {
        for (int attempt = 0; attempt < 8; attempt++) {
            if (sends.findById(feedbackId).orElseThrow().getState() == FeedbackSendState.DONE) return;
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    private void providerRefuses(boolean refuses) {
        provider.updateFailure = refuses ? Failure.BEFORE_CREATE : Failure.NONE;
        provider.retraction = refuses ? CopyUpdateKind.TRANSIENT : CopyUpdateKind.GONE;
        provider.deletion = refuses ? CopyUpdateKind.TRANSIENT : CopyUpdateKind.GONE;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldTakeAMarkedCommentBackWhenAnAdminRetriesTheRemovalThatEnded(boolean otherAccount) {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        provider.otherAccount = otherAccount;
        providerRefuses(!otherAccount);
        mark(supportingResult.getId());
        sendUntilItEnds();
        assertThat(provider.physical).doesNotContainValue("This feedback was withdrawn.");
        assertThat(staff.detail(workspace.getId(), feedbackId).markedComment()).isEqualTo(MarkedCommentState.ON_WORK);

        provider.otherAccount = false;
        providerRefuses(false);
        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical.values()).containsExactly("This feedback was withdrawn.");
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(staff.detail(workspace.getId(), feedbackId).markedComment())
                .isEqualTo(MarkedCommentState.TAKEN_BACK);
    }

    private String refusedRetry() {
        long queued = queuedActions();
        var refusal = catchThrowableOfType(
                ResponseStatusException.class, () -> store.retry(workspace.getId(), feedbackId, developerId));
        assertThat(queuedActions()).isEqualTo(queued);
        return refusal.getMessage();
    }

    private long queuedActions() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE workspace_id = ?", Long.class, workspace.getId()));
    }

    @Test
    void shouldRefuseARetryWithoutAMarkTheSameWhetherOrNotTheDeveloperAskedToRemoveTheComment() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        String neverAsked = refusedRetry();

        providerRefuses(true);
        disagree(card(supportingResult), true);
        String whileTheRemovalRuns = refusedRetry();
        sendUntilItEnds();
        String afterItEnded = refusedRetry();

        assertThat(List.of(whileTheRemovalRuns, afterItEnded)).containsOnly(neverAsked);
        assertThat(staff.detail(workspace.getId(), feedbackId).markedComment()).isNull();
    }

    @Test
    void shouldShowStaffAMarkedCommentTheSameWhetherOrNotTheDeveloperAskedToRemoveIt() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(supportingResult);
        providerRefuses(true);
        mark(supportingResult.getId());
        String whileTheEditRuns = detail();
        sendUntilItEnds();
        String neverAsked = detail();

        disagree(card, true);
        String whileTheRemovalRuns = detail();
        store.retry(workspace.getId(), feedbackId, developerId);
        sendUntilItEnds();
        String afterItEnded = detail();
        providerRefuses(false);
        store.retry(workspace.getId(), feedbackId, developerId);
        sendUntilItEnds();

        assertThat(List.of(whileTheEditRuns, whileTheRemovalRuns, afterItEnded)).containsOnly(neverAsked);
        assertThat(provider.physical).isEmpty();
    }

    private String detail() {
        return mapper.writeValueAsString(staff.detail(workspace.getId(), feedbackId));
    }

    /** The first note rests on a marked result. The developer asked to remove the second. Neither left the work. */
    private UUID markedAndAskedNotesThatStayed() {
        Result other = negativeResult();
        prepareSeparateSupport(other);
        sender.send(workspace.getId(), feedbackId);
        UUID card = card(other);
        providerRefuses(true);
        disagree(card, true);
        mark(supportingResult.getId());
        sendUntilItEnds();
        providerRefuses(false);
        provider.corrected.clear();
        provider.deleted.clear();
        return card;
    }

    /** Staff learn of the retry only what the mark says, so it leaves alone what only the developer asked for. */
    @Test
    void shouldTouchOnlyTheMarkedCommentWhenAnAdminRetries() {
        markedAndAskedNotesThatStayed();
        // The try to put this comment back lost its answer: a correction of all copies would write its words again.
        PostgreSQLTestContainer.ownerJdbc().update("""
          WITH summary AS (
            UPDATE feedback_copy SET removal_asked_at=NULL WHERE feedback_id=? AND position=0 RETURNING id
          )
          UPDATE comment_placement SET state='RETRACTED',readback='TRANSIENT',last_error='No answer.',stop_reason=NULL
          WHERE copy_id IN (SELECT id FROM summary)
          """, feedbackId);

        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);

        // The comment that stays does not keep the send open.
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.corrected).containsExactly(children().get(1).getId());
        assertThat(provider.restored).isEmpty();
        assertThat(provider.deleted).isEmpty();
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.RETRACTED, FeedbackCopyState.RETRACTED, FeedbackCopyState.POSTED);
    }

    @Test
    void shouldTryAFailedRemovalAgainWhenTheDeveloperAsksWhileTheRetryOfAnAdminRuns() {
        UUID card = markedAndAskedNotesThatStayed();
        store.retry(workspace.getId(), feedbackId, developerId);

        disagree(card, true);
        sendUntilItEnds();

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
        assertThat(provider.deleted)
                .containsExactlyInAnyOrder(
                        children().get(0).getId(), children().get(2).getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldShowRemovalOnlyAfterTheLastPostedCommentDisappears(IdentityProviderType type) {
        long first = workspace.getId();
        boolean github = type == IdentityProviderType.GITHUB;
        long providerId = Objects.requireNonNull((github ? ensureGitHubProvider() : ensureGitLabProvider()).getId());
        var repo = new Repository();
        repo.setNativeId(123L);
        repo.setProviderId(providerId);
        repo.setName("feedback");
        repo.setNameWithOwner("feedback-org/feedback");
        repo.setHtmlUrl("https://example.test/feedback-org/feedback");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        var saved = context.getBean(RepositoryRepository.class).save(repo);
        var pull = new PullRequest();
        pull.setProviderId(providerId);
        pull.setRepository(saved);
        pull.setNativeId(4123L);
        pull.setNumber(31);
        pull.setState(Issue.State.OPEN);
        pull.setTitle("Change");
        long local = context.getBean(PullRequestRepository.class).save(pull).getId();
        reviewPullRequest(local);
        prepare(false);
        sender.send(first, feedbackId);
        UUID firstFeedback = feedbackId;

        workspace = createWorkspace(
                "also-monitoring", "Also monitoring", "another-org", AccountType.ORG, persistUser("another-owner"));
        long ws = workspace.getId();
        developerId = Objects.requireNonNull(ensureAdminMembership(workspace).getAccountId());
        reviewPullRequest(local);
        prepare(true);
        var summary = children().getFirst();
        var note = children().getLast();
        String ref = github ? "PRRC_567" : "567";
        String overview = github ? "IC_568" : "568";
        String noteRef = github ? ref : "gid://gitlab/DiffNote/567";
        String summaryRef = github ? overview : "gid://gitlab/DiscussionNote/568";
        provider.references.put(note.getId(), noteRef);
        provider.references.put(summary.getId(), summaryRef);
        sender.send(ws, feedbackId);
        UUID about = card(supportingResult);
        var tx = new TransactionTemplate(transactionManager);
        var event = EventContext.forSync(first, RepositoryRef.from(saved), type, AT);
        long parent = github ? 4123L : local;
        var marks = context.getBean(DeletedComments.class);
        tx.executeWithoutResult(status -> {
            if (!github) {
                marks.mark(saved.getId(), type, parent + 1, false, List.of(noteRef));
                marks.mark(saved.getId(), type, parent, false, List.of(noteRef + "0"));
                return;
            }
            context.publishEvent(new ScmDomainEvent.ReviewCommentDeleted(23L, parent + 1, ref, event));
            context.publishEvent(new ScmDomainEvent.ReviewCommentDeleted(23L, parent, ref + "0", event));
            context.publishEvent(new ScmDomainEvent.ReviewCommentDeleted(23L, parent, null, event));
        });
        assertThat(children()).extracting(FeedbackCopy::getSeen).containsOnly("PRESENT");

        var deleted = new ScmDomainEvent.ReviewCommentDeleted(23L, parent, ref, event);
        tx.executeWithoutResult(status -> {
            if (github) context.publishEvent(deleted);
            else marks.mark(saved.getId(), type, parent, false, List.of(noteRef));
        });
        assertThat(children()).extracting(FeedbackCopy::getSeen).containsExactly("PRESENT", "GONE");
        assertThat(children().getLast().getExternalUrl()).isNull();
        var detail = staff.detail(ws, feedbackId);
        assertThat(detail.copies())
                .extracting(copy -> copy.state())
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.RETRACTED);
        assertThat(detail.copyCounts().posted()).isOne();
        assertThat(detail.copyCounts().retracted()).isOne();
        assertThat(copyOf(about).state()).isEqualTo(FeedbackCardCopyState.POSTED);

        tx.executeWithoutResult(status -> {
            if (!github) {
                marks.mark(saved.getId(), type, parent, false, List.of(summaryRef, noteRef));
                return;
            }
            context.publishEvent(new ScmDomainEvent.CommentDeleted(24L, local, overview, event));
            context.publishEvent(deleted);
        });
        tx.executeWithoutResult(status -> copies.confirmCorrection(ws, feedbackId, note.getId(), "POSTED"));
        assertThat(children()).extracting(FeedbackCopy::getSeen).containsOnly("GONE");
        assertThat(copyOf(about)).isEqualTo(new FeedbackCopySummaryDTO(FeedbackCardCopyState.REMOVED, null, false));
        assertThat(copies.withRemovableCopy(ws, developerId, List.of(about), List.of(itemId)))
                .isEmpty();
        refuseRetry(feedbackId);
        assertThatThrownBy(() -> store.recheck(ws, feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(first, firstFeedback))
                .extracting(FeedbackCopy::getSeen)
                .containsExactly("PRESENT");
    }

    private void reviewPullRequest(long sourceId) {
        jdbc.update(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',?,now()) ON CONFLICT DO NOTHING",
                workspace.getId(),
                sourceId);
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item WHERE workspace_id=? AND kind='scm.pull_request' AND source_id=?",
                Long.class,
                workspace.getId(),
                sourceId)));
        workIs(itemId, "github:123#31");
        prepareDelivery();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishRemovingTheRemainingComment(boolean deletedFirst) {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        UUID about = card(supportingResult);
        var summary = children().getFirst();
        var note = children().getLast();
        if (deletedFirst) deletedOnWork(note);
        disagree(about, true);
        if (!deletedFirst) deletedOnWork(note);
        assertThat(children().getLast().getRemovalAskedAt() == null).isEqualTo(deletedFirst);

        sendUntilItEnds();

        assertThat(copyOf(about).state()).isEqualTo(FeedbackCardCopyState.REMOVED);
        assertThat(provider.deleted).containsExactly(summary.getId());
        assertThat(provider.physical).isEmpty();
    }

    @Test
    void shouldSkipACorrectionWhenTheCommentDisappearsDuringTheWait() {
        prepare(false);
        long ws = workspace.getId();
        sender.send(ws, feedbackId);
        var copy = children().getFirst();
        disagree(card(supportingResult), true);
        var owner = claimSend(feedbackId);
        deletedOnWork(copy);

        assertThat(corrections.admitCorrection(ws, feedbackId, owner, copy.getId(), false))
                .isEqualTo(CorrectionAdmission.SKIPPED);
        transactions.error(ws, feedbackId, owner);
        assertThat(children().getFirst().getLastError()).isNull();
        finishSend(feedbackId, owner, false);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @Test
    void shouldNotRetractADeletedCommentWhenItsResultIsMarked() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        deletedOnWork(children().getFirst());
        mark(supportingResult.getId());
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldSettleAFailedRemovalWhenSomeoneDeletesTheComment(boolean marked) {
        prepare(false);
        long ws = workspace.getId();
        sender.send(ws, feedbackId);
        UUID about = card(supportingResult);
        UUID markId = marked ? mark(supportingResult.getId()) : null;
        if (marked) sendUntilItEnds();
        disagree(about, true);
        provider.otherAccount = true;
        sendUntilItEnds();
        var failed = children().getFirst();
        assertThat(failed.getState()).isEqualTo(marked ? FeedbackCopyState.RETRACTED : FeedbackCopyState.POSTED);
        assertThat(failed.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
        assertThat(failed.getLastError()).isNotBlank();
        if (marked) assertThat(failed.getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
        assertThat(copyOf(about).state()).isEqualTo(FeedbackCardCopyState.REMOVAL_ASKED);
        int writes = provider.updates;

        deletedOnWork(failed);

        var gone = children().getFirst();
        assertThat(gone.getReadback()).isNull();
        assertThat(gone.getLastError()).isNull();
        assertThat(gone.getStopReason()).isNull();
        assertThat(copyOf(about)).isEqualTo(new FeedbackCopySummaryDTO(FeedbackCardCopyState.REMOVED, null, false));
        provider.otherAccount = false;
        if (markId != null) remove(markId);
        sendUntilItEnds();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.updates).isEqualTo(writes);
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.physical).isEmpty();
    }

    @Test
    void shouldFinishARetractionEvenIfAnInconclusiveReadArrivesAfterDeletion() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var copy = children().getFirst();
        disagree(card(supportingResult), true);
        deletedOnWork(copy);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> copies.recordError(
                        workspace.getId(), feedbackId, copy.getId(), null, "TRANSIENT", "Late read"));
        assertThat(children().getFirst().getSeen()).isEqualTo("GONE");
        newSender().send(workspace.getId(), feedbackId);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
    }

    @Test
    void shouldNotRestoreACommentThatSomeoneDeleted() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        deletedOnWork(children().getFirst());
        withdraw();
        sendUntilItEnds();
        restore();
        sendUntilItEnds();

        assertThat(children().getFirst().deletedOnWork()).isTrue();
        assertThat(provider.summaryCreates).isOne();
        assertThat(provider.updates).isZero();
        assertThat(provider.deleted).isEmpty();
        assertThat(provider.physical).isEmpty();
    }
}
