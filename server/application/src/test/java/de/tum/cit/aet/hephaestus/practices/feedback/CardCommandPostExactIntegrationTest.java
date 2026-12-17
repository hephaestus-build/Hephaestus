package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.framework.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.practices.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.practices.model.ResultFacts;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code POST_EXACT} on the card (CARD-COMMANDS § 4.3, § 12); {@code CardCommandReverseIntegrationTest} restores. */
class CardCommandPostExactIntegrationTest extends AbstractCardCommandIntegrationTest {

    private static final FeedbackCheckFacts FACTS =
            new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false);

    @Autowired
    MeterRegistry meters;

    @Autowired
    FeedbackContentDigest digests;

    @Autowired
    WorkCopyGenerationRepository generations;

    // The mocks of CardOfReplacedFeedbackIntegrationTest, so that both share one reviewed context.
    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    RegisteredItemLabels itemLabels;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    @MockitoSpyBean
    Clock clock;

    /**
     * Evidence authorization has its own tests. The fixture's result has no capture custody, so the real policy admits
     * none of it: here the page shows the evidence of each card, which is then a full card. A card that shows only its
     * copy posts no missed words; {@code CardOfReplacedFeedbackIntegrationTest} proves it.
     */
    @BeforeEach
    void readAsThePerson() {
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(currentDeveloper.currentDeveloperIdElseThrow()).thenReturn(developerId);
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(resultVisibility.permitsShown(anyLong(), anyCollection(), any(SourceUsePurpose.class)))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .collect(Collectors.toSet()));
    }

    /** Each card of this class rests on the review's result, so the page shows its words. */
    @Override
    UUID page(UUID review) {
        UUID page = super.page(review);
        bind(feedback.findById(page).orElseThrow(), supportingResult);
        return page;
    }

    /** The confirmation takes the place of the seal's deadline, and the composed words post unchanged (ADR 0122). */
    @Test
    void shouldPostTheMissedWordsUnchangedByTheConfirmationsDeadlineAndSettleDone() {
        var page = missed();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        UUID operationId = UUID.randomUUID();
        double done = count("done");

        var command = accepted(send(page, operationId, card.path("revision").asString(), "POST_EXACT"));

        assertThat(command.path("state").asString()).isEqualTo("PENDING");
        assertThat(command.path("command").asString()).isEqualTo("POST_EXACT");
        Instant confirmedAt = Instant.parse(command.path("confirmedAt").asString());
        var staged = card(page);
        assertThat(staged.path("copyState").asString()).isEqualTo("STAGED");
        assertThat(Instant.parse(staged.path("deadlineAt").asString()))
                .isEqualTo(confirmedAt.plus(OnWorkCopyDeadline.AFTER_SEAL));
        assertThat(staged.path("pendingCommand").path("operationId").asString()).isEqualTo(operationId.toString());

        run();

        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(provider.physical)
                .containsEntry(
                        FeedbackIds.copy(feedbackId, FeedbackCopyKind.SUMMARY, 0), "Add a focused regression test.")
                .containsEntry(FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 1), "Cover the failure case.");
        var settled = command(page, operationId);
        assertThat(settled.path("state").asString()).isEqualTo("DONE");
        assertThat(settled.path("reason").isMissingNode()).isTrue();
        assertThat(card(page).path("copyState").asString()).isEqualTo("POSTED");
        assertThat(count("done")).isEqualTo(done + 1);
    }

    /** A send that misses the confirmation's deadline withholds the copy again, and the card shows it as before. */
    @Test
    void shouldSettleRefusedDeadlineWhenTheSendMissesTheConfirmationsDeadline() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        double refused = count("refused");
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        jdbc.update("UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE id = ?", newestSend());

        ActionTestSupport.endStale(context, newestSend());

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("deadline");
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        });
        assertThat(provider.summaryCreates).isZero();
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("allowedCommands").get(0).asString()).isEqualTo("POST_EXACT");
        assertThat(count("refused")).isEqualTo(refused + 1);
    }

    /** The work moved on after the confirmation, so its first write is refused (G26). */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {
                "ITEM_GONE",
                "ITEM_CLOSED",
                "ITEM_MERGED",
                "ITEM_STATE_INELIGIBLE",
                "ISSUE_SNAPSHOT_CHANGED",
                "REVIEWED_VERSION_CHANGED",
                "SOURCE_BRANCH_MISSING"
            })
    void shouldSettleRefusedWorkMovedOnWhenTheWorkMovedOnBeforeTheFirstWrite(FeedbackStopReason reason) {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        refuse(reason);

        run();

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("work-moved-on");
        assertThat(children()).noneSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(provider.summaryCreates).isZero();
    }

    /** A policy that refuses the post already at the confirmation rejects it, and nothing is recorded (G26). */
    @Test
    void shouldRejectAPostThatThePolicyRefusesAtTheConfirmation() {
        var page = missed();
        refuse(FeedbackStopReason.ITEM_CLOSED);
        var checks = current().getChecks();
        long before = writes();

        String revision = card(page).path("revision").asString();
        assertThat(rejected(send(page, UUID.randomUUID(), revision, "POST_EXACT")))
                .isEqualTo("card-command.rejected.not-allowed-now");

        assertThat(writes()).isEqualTo(before);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        assertThat(current().getChecks()).isEqualTo(checks);
    }

    /** A newer review's copy took the copy lane's next generation, so the older words would supersede it (G26). */
    @Test
    void shouldOfferNoPostExactWhileANewerCopyOfTheWorkIsStaged() {
        var page = missed();
        String marker = Objects.requireNonNull(children().getFirst().getWriteMarker());
        int generation = Integer.parseInt(marker.replaceAll(".* gen=([0-9]+) .*", "$1"));
        var newer = onAnotherReview(FeedbackState.READY, FeedbackCopyState.PLANNED);
        jdbc.update(
                "UPDATE feedback_copy SET write_marker=? WHERE feedback_id=?",
                marker.replace(" gen=" + generation + " ", " gen=" + (generation + 1) + " "),
                newer.getId());
        long before = writes();

        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("DEADLINE_PASSED");
        assertThat(card.path("allowedCommands").isEmpty()).isTrue();
        String revision = card.path("revision").asString();
        assertThat(rejected(send(page, UUID.randomUUID(), revision, "POST_EXACT")))
                .isEqualTo("card-command.rejected.not-allowed-now");
        assertThat(writes()).isEqualTo(before);
    }

    /**
     * A newer review's seal holds the copy lane while the person confirms, so the card's read cannot see its copy. The
     * post waits for the seal to commit, finds the newer copy, and is rejected with nothing recorded (G26).
     */
    @Test
    void shouldRejectAPostWhenANewerReviewSealsWhileThePersonConfirms() {
        var page = missed();
        String revision = card(page).path("revision").asString();
        String marker = Objects.requireNonNull(children().getFirst().getWriteMarker());
        var parsed = DeliveryKeys.workMarkerOf(marker).orElseThrow();
        String lane = Objects.requireNonNull(parsed.lane());
        long before = writes();
        var held = new CountDownLatch(1);
        var seal =
                CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager).executeWithoutResult(_ -> {
                    var newer = onAnotherReview(FeedbackState.READY, FeedbackCopyState.PLANNED);
                    int generation = generations.next(workspace.getId(), developerId, lane);
                    jdbc.update(
                            "UPDATE feedback_copy SET write_marker=? WHERE feedback_id=?",
                            marker.replace(" gen=" + parsed.gen() + " ", " gen=" + generation + " "),
                            newer.getId());
                    held.countDown();
                    awaitAWaiter();
                }));
        // A seal that fails before it holds the lane fails the test with its own exception.
        CompletableFuture.anyOf(seal, CompletableFuture.runAsync(() -> awaitUninterruptibly(held)))
                .join();
        assertThat(held.getCount()).isZero();

        var response = client.mutate()
                .responseTimeout(Duration.ofSeconds(60))
                .build()
                .post()
                .uri(path(page) + "/card/commands")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("operationId", UUID.randomUUID(), "revision", revision, "command", "POST_EXACT"))
                .exchange();

        assertThat(rejected(response)).isEqualTo("card-command.rejected.not-allowed-now");
        seal.join();
        assertThat(writes()).isEqualTo(before);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
    }

    /** An admin's restore while a post waits does not make the post a restore, so a failed note refuses it (G26). */
    @Test
    void shouldSettleAPostRefusedBesideAFailedNoteWhenAnAdminRestoresWhileItWaits() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        var command =
                accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(feedbackId)
                .action(FeedbackDecisionAction.RESTORE)
                .actorAccountId(
                        Objects.requireNonNull(persistAccount("Second admin").getId()))
                .note("Restore this guidance.")
                .decidedAt(Instant.parse(command.path("confirmedAt").asString()).plusSeconds(1))
                .build());
        provider.noteFailure = Failure.NOT_SENT;

        run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
        assertRefusedAttemptLimit(page, operationId);
    }

    /** A copy on a result marked incorrect stays withheld, and the post is done without it (G26). */
    @Test
    void shouldPostOnlyTheMissedCopiesOnACorrectResult() {
        var page = missed();
        var incorrect = negativeResult();
        trace(current(), Map.of("SUMMARY:0", supportingResult.getId(), "LINE_NOTE:1", incorrect.getId()));
        markIncorrect(incorrect.getId());
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));

        run();

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("DONE");
        var note = children().get(1);
        assertThat(note.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(note.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        assertThat(provider.physical).doesNotContainKey(note.getId());
    }

    /**
     * An admin's rejection cancels the post before its first write, and no adapter ends the cancelled send. The command
     * settles at once, as for a withdrawal in that window, and counts once (G26).
     */
    @Test
    void shouldSettleRefusedAttemptLimitOnceWhenAnAdminRejectsThePost() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        double refused = count("refused");

        store.decide(
                workspace.getId(),
                feedbackId,
                developerId,
                new FeedbackDecisionInput(
                        FeedbackDecisionAction.REJECT,
                        null,
                        "Do not send this guidance.",
                        digests.current(workspace.getId(), feedbackId)));
        run();

        assertRefusedAttemptLimit(page, operationId);
        assertThat(count("refused")).isEqualTo(refused + 1);
    }

    /** A withdrawal while the post waits refuses it as an admin's rejection does (G26). */
    @Test
    void shouldSettleRefusedAttemptLimitWhenTheCopyIsWithdrawnWhileThePostWaits() {
        var page = missed();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));

        withdraw();
        run();

        assertRefusedAttemptLimit(page, operationId);
    }

    /** A restore that the merged work refuses leaves the copies retracted, and the withdrawal stands (G15, G26). */
    @Test
    void shouldSettleRefusedWorkMovedOnWhenTheWorkMergedBeforeTheRestore() {
        var page = withdrawn();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        refuse(FeedbackStopReason.ITEM_MERGED);

        run();

        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("work-moved-on");
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED));
        var card = card(page);
        assertThat(card.path("copyState").asString()).isEqualTo("WITHDRAWN");
        assertThat(card.path("withdrawnBy").asString()).isEqualTo("PERSON");
        // The policy found that the work moved on, so no restore is offered again (G22).
        assertThat(card.path("allowedCommands").isEmpty()).isTrue();
    }

    /** A restore acts only on the copies that reached the work, so a note that never did leaves it done (G26). */
    @Test
    void shouldSettleARestoreDoneBesideANoteThatNeverReachedTheWork() {
        var page = withdrawn();
        jdbc.update(
                "UPDATE feedback_copy SET state='FAILED' WHERE id=?",
                children().get(1).getId());
        UUID operationId = UUID.randomUUID();
        double done = count("done");
        double refused = count("refused");
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));

        run();

        assertThat(command(page, operationId).path("state").asString()).isEqualTo("DONE");
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(count("done")).isEqualTo(done + 1);
        assertThat(count("refused")).isEqualTo(refused);
    }

    /** A restore that leaves a retracted copy off the work, here one that the provider no longer has, is refused. */
    @Test
    void shouldSettleRefusedAttemptLimitWhenARestoreLeavesACopyRetracted() {
        var page = posted();
        accepted(send(page, UUID.randomUUID(), card(page).path("revision").asString(), "WITHDRAW"));
        run();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));

        run();

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertRefusedAttemptLimit(page, operationId);
    }

    /** A refusal of the policy before the confirmation does not say that the work moved on after it (G26). */
    @Test
    void shouldSettleARestoreRefusedAttemptLimitWhenThePolicyRefusedBeforeTheConfirmation() {
        var page = withdrawn();
        UUID operationId = UUID.randomUUID();
        var command =
                accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        cancelSend();
        refused(
                FeedbackStopReason.ITEM_CLOSED,
                Instant.parse(command.path("confirmedAt").asString()).minusSeconds(1));

        end(ActionStopReason.COMPLETED, true);

        assertRefusedAttemptLimit(page, operationId);
    }

    /**
     * A restore leaves the feedback's own state as it was, so a withholding there does not say that the work moved on
     * after the confirmation (G26).
     */
    @Test
    void shouldSettleARestoreRefusedAttemptLimitBesideAnEarlierWithholding() {
        var page = withdrawn();
        UUID operationId = UUID.randomUUID();
        accepted(send(page, operationId, card(page).path("revision").asString(), "POST_EXACT"));
        cancelSend();
        jdbc.update("UPDATE feedback SET state='WITHHELD', stop_reason='ITEM_CLOSED' WHERE id=?", feedbackId);

        end(ActionStopReason.COMPLETED, true);

        assertRefusedAttemptLimit(page, operationId);
    }

    /** From now on, every check of the delivery policy refuses for {@code reason}. */
    private void refuse(FeedbackStopReason reason) {
        // doAnswer, since when(…) would call the stub that it replaces.
        doAnswer(call -> new FeedbackCheck(call.getArgument(1), false, reason, Instant.now(), FACTS))
                .when(gate)
                .evaluate(any(), any(), anyBoolean());
    }

    /** Waits until another transaction waits for this one, as the confirmation waits for the seal's lane. */
    private void awaitAWaiter() {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype = 'transactionid'"
                                + " AND transactionid = pg_current_xact_id()::xid",
                        Long.class))
                == 0) {
            if (System.nanoTime() > deadline) throw new IllegalStateException("The confirmation never waited.");
            LockSupport.parkNanos(Duration.ofMillis(50).toNanos());
        }
    }

    private static boolean awaitUninterruptibly(CountDownLatch latch) {
        try {
            return latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void assertRefusedAttemptLimit(UUID page, UUID operationId) {
        var command = command(page, operationId);
        assertThat(command.path("state").asString()).isEqualTo("REFUSED");
        assertThat(command.path("reason").asString()).isEqualTo("attempt-limit");
    }

    /** Records a refusal of the delivery policy, checked at {@code checkedAt}. */
    private void refused(FeedbackStopReason reason, Instant checkedAt) {
        var check = new FeedbackCheck(FeedbackCheckStage.EGRESS, false, reason, checkedAt, FACTS);
        new TransactionTemplate(transactionManager).executeWithoutResult(_ -> {
            var checks = new EnumMap<FeedbackCheckStage, FeedbackChecks>(FeedbackCheckStage.class);
            checks.putAll(current().getChecks());
            checks.put(FeedbackCheckStage.EGRESS, new FeedbackChecks(List.of(check), checkedAt));
            feedback.updateChecks(workspace.getId(), feedbackId, checks);
        });
    }

    private double count(String outcome) {
        return meters.counter(PracticeMetrics.CARD_COMMANDS, "command", "post_exact", "outcome", outcome)
                .count();
    }
}
