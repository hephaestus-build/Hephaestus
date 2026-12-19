package de.tum.cit.aet.hephaestus.mentor.agent.conversation.turn;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.core.EvaluationObservations;
import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.mentor.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.ConversationCopyOutcome;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.ConversationCopyReceipt;
import de.tum.cit.aet.hephaestus.observability.StructuredLogKeys;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * Ends a turn's attempts: records the cost of each attempt's ended model calls when it ends or its lease expires, and
 * settles the conversational feedback Hephaestus's answer showed
 * ({@code docs/contributor/unified-pi-runtime.mdx} § Delivery of shown feedback).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "conversation-turn")
public class ConversationTurnCompletion {

    private static final Logger log = LoggerFactory.getLogger(ConversationTurnCompletion.class);

    public static final String COULD_NOT_START = "Hephaestus could not start. Try again in a moment.";

    public static final String TOOK_TOO_LONG = "Hephaestus took too long to reply and stopped. Try again.";

    /** A turn whose workspace authority narrowed while it ran (ADR 0134). */
    public static final String ACCESS_CHANGED =
            "Access to this workspace changed while Hephaestus replied, so it stopped. Ask again to get an answer.";

    static final String NOT_SHOWN = "Hephaestus's answer did not show the feedback.";
    static final String CUT_OFF = "Hephaestus's answer stopped or failed after it showed the feedback.";
    static final String LEASE_LOST = "Hephaestus's answer was lost while it showed the feedback.";
    static final String SILENCED = "Silent Mode kept Hephaestus's answer from Slack.";
    static final String SLACK_UNCERTAIN = "Slack did not confirm what Hephaestus's answer showed.";
    static final String UNVERIFIABLE = "Hephaestus could not check whether its answer showed the feedback.";
    static final String SLACK_PARTLY = "Slack showed only part of what Hephaestus's answer showed of the feedback.";

    /**
     * The {@code detail} of an ended turn that its sandbox did not report a kind of failure for. Every series of the
     * completed counter carries the tag, so its values stay the sandbox's closed failure details and this one.
     */
    static final String NO_DETAIL = "none";

    private @Nullable EvaluationObservations evaluation;

    @Autowired(required = false)
    void observeEvaluation(EvaluationObservations observer) {
        evaluation = observer;
    }

    private final ConversationTurnService turns;
    private final ConversationClaims conversationClaims;
    private final ConversationReceiptAnswers answers;
    private final LlmUsageEventRepository usage;
    private final MeterRegistry meters;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    /**
     * Sends the host's newest partial answer to readers; no row stores it.
     *
     * @param startedAt when the attempt started, for its first partial answer, which times the attempt's first token;
     *     {@code null} for every later one
     */
    public boolean progress(
            TurnAttempt turn, ConversationTurnProgress.Update update, @Nullable Instant startedAt, boolean cold) {
        boolean sent = turns.updatePartial(turn.workspaceId(), turn.turnId(), turn.attempt(), turn.runId(), update);
        if (sent && startedAt != null) {
            firstToken(meters, cold).record(Duration.between(startedAt, clock.instant()));
        }
        return sent;
    }

    /**
     * How an attempt ended: as its host reported, or as the server decided when the host could not report.
     *
     * @param entries every Pi entry the attempt appended; none when the server ends it
     * @param error what the developer reads about a failed turn
     * @param cause what the operator reads about it in the server log and on the turn: the host's reason and kind of
     *     failure, or why the server ended the attempt itself. It is logged and stored as given, so it names closed
     *     kinds and classes, never a host's, a provider's or an exception's text.
     * @param lastFailedCall the attempt's last model call that failed, as the server's LLM proxy saw it; {@code null}
     *     when none did
     * @param lastPartial the partial answer this server sent last, which readers may have seen; {@code null} before
     *     the first
     */
    public record Ending(
            ConversationTurn.Status outcome,
            List<JsonNode> entries,
            @Nullable String error,
            @Nullable String cause,
            @Nullable ModelCallFailure lastFailedCall,
            @Nullable JsonNode lastPartial) {}

    /**
     * Ends the attempt, bills it, and records and logs why a failed attempt failed. With the end, it records the
     * receipts the feedback the attempt claimed is due, except for a Slack answer that ended {@code DONE}: what Slack
     * shows settles that one.
     */
    @Transactional
    public ConversationTurn end(long workspaceId, UUID turnId, int epoch, UUID runId, Ending ending) {
        return finished(
                turns.end(
                        workspaceId,
                        turnId,
                        epoch,
                        runId,
                        new ConversationTurnService.Ending(
                                ending.outcome(), ending.entries(), ending.lastPartial(), ending.error())),
                epoch,
                ending);
    }

    /**
     * Ends, for the server, the attempt of a locked turn whose run's holder did not end it, as {@link #end} does for the
     * holder; nothing the holder wrote is stored ({@link ConversationTurnService#endWithoutHolder}). The caller ends the run.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConversationTurn endWithoutHolder(ConversationTurn locked, Ending ending) {
        int attempt = locked.getAttempt();
        return finished(
                turns.endWithoutHolder(locked, ending.outcome(), ending.error(), ending.lastPartial()),
                attempt,
                ending);
    }

    private ConversationTurn finished(ConversationTurnService.EndedTurn ended, int attempt, Ending ending) {
        ConversationTurn turn = ended.turn();
        long workspaceId = turn.getWorkspaceId();
        UUID turnId = turn.getId();
        String status = turn.getStatus().name().toLowerCase(Locale.ROOT);
        String detail = null;
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "conversation.turn.ended")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("turn.id", turnId)
                .addKeyValue("turn.attempt", attempt)
                .addKeyValue("turn.outcome", status)
                .addKeyValue("turn.surface", turn.getSurface().name().toLowerCase(Locale.ROOT))
                .log("Conversation turn ended"));
        if (turn.getStatus() == ConversationTurn.Status.FAILED) {
            String failureCause =
                    ended.contextLost() || ending.cause() == null ? turn.getFailureCause() : ending.cause();
            detail = turns.sandboxDetail(failureCause);
            ModelCallFailure lastFailedCall = ending.lastFailedCall();
            turns.recordFailure(
                    turn,
                    failureCause,
                    lastFailedCall == null ? null : lastFailedCall.kind(),
                    lastFailedCall == null ? null : lastFailedCall.status());
            // After commit: a rolled-back end is repeated by its host and would log the failure twice.
            String cause = failureCause == null ? turn.getError() : failureCause;
            TransactionCallbacks.afterCommit(() -> log.warn(
                    "conversation turn {} attempt {} failed: {}; last failed model call: {}",
                    turnId,
                    attempt,
                    cause,
                    lastFailedCall == null ? "none" : lastFailedCall.describe()));
        }
        bill(workspaceId, turnId, attempt);
        if (turn.getSurface() != ConversationTurn.Surface.SLACK || turn.getStatus() != ConversationTurn.Status.DONE) {
            // The app shows what a DONE answer showed; a stopped or failed answer may have shown what it called.
            receiptsDue(
                    turn,
                    turn.getStatus() == ConversationTurn.Status.DONE ? null : Set.of(),
                    ended.feedbackCalled(),
                    ConversationCopyOutcome.FAILED,
                    CUT_OFF,
                    NOT_SHOWN);
        }
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM)
            completed(
                    switch (turn.getStatus()) {
                        case STOPPED -> "stopped";
                        case FAILED -> "failed";
                        default -> "success";
                    },
                    detail);
        Instant started = turn.getStartedAt();
        Instant finished = turn.getFinishedAt();
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM && started != null && finished != null) {
            duration(meters).record(Duration.between(started, finished));
        }
        return turn;
    }

    /**
     * Records, in the caller's transaction, the receipts of the feedback a Slack answer claimed by what reached the
     * developer: the feedback whose words Slack shows is delivered, feedback Slack shows only in part stays
     * unconfirmed, and any other was not shown.
     *
     * @param shownInSlack the feedback whose every word the Slack reply shows
     * @param partlyShownInSlack the feedback of which the Slack reply shows some words but not all
     */
    @Transactional
    public void recordDelivery(
            long workspaceId, UUID turnId, Collection<UUID> shownInSlack, Collection<UUID> partlyShownInSlack) {
        receiptsDue(
                turns.require(workspaceId, turnId),
                Set.copyOf(shownInSlack),
                Set.copyOf(partlyShownInSlack),
                ConversationCopyOutcome.FAILED,
                SLACK_PARTLY,
                NOT_SHOWN);
    }

    /** Leaves the feedback a Slack answer claimed unconfirmed when Slack cannot tell what the answer showed. */
    @Transactional
    public void recordUncertain(long workspaceId, UUID turnId) {
        receiptsDue(
                turns.require(workspaceId, turnId),
                Set.of(),
                Set.of(),
                ConversationCopyOutcome.UNCONFIRMED,
                SLACK_UNCERTAIN,
                NOT_SHOWN);
    }

    private enum SilenceReason {
        SILENT_MODE
    }

    /** Records no shown feedback when Silent Mode keeps the complete Slack reply inside the instance. */
    @Transactional
    public void recordSilenced(long workspaceId, UUID turnId) {
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.Silence(workspaceId, turnId, SilenceReason.SILENT_MODE));
        receiptsDue(
                turns.require(workspaceId, turnId),
                Set.of(),
                Set.of(),
                ConversationCopyOutcome.FAILED,
                SLACK_PARTLY,
                SILENCED);
    }

    /**
     * Bills an attempt whose run lost its holder ({@link ConversationTurnService#takeBack(ConversationTurn, boolean)}) or that was
     * taken back. With it, the
     * feedback it claimed is due an unconfirmed receipt: its host may have shown the words, and the next attempt's
     * brief does not list it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void billLostAttempt(ConversationTurnService.LostAttempt lost) {
        billLost(lost);
    }

    private void billLost(ConversationTurnService.LostAttempt lost) {
        ConversationTurn turn = lost.turn();
        long workspaceId = turn.getWorkspaceId();
        UUID turnId = turn.getId();
        events.publishEvent(new ConversationReceiptsDue(
                workspaceId,
                turnId,
                lost.startedAt(),
                lost.lostAt(),
                Set.of(),
                Set.of(),
                ConversationCopyOutcome.UNCONFIRMED,
                LEASE_LOST,
                NOT_SHOWN));
        bill(workspaceId, turnId, lost.attempt());
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM
                && turn.getStatus() == ConversationTurn.Status.QUEUED) {
            meters.counter(AgentMetrics.CONVERSATION_TURN_RETRIED).increment();
        }
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM) completed("lease_expired", null);
    }

    /**
     * Bills an attempt that the ledger took back ({@link ConversationTurnService#requeueRunning}). A turn that is gone
     * by now has no claim to settle: the deletion unlinks every copy from it. If usage rows still name the turn, their
     * cost is recorded, but not the turn's surface or status. A person's erasure detaches those rows from the turn
     * ({@code AgentPersonDataCatalog}), so after it nothing is recorded.
     */
    @ApplicationModuleListener
    public void billTakenBack(ConversationLedgerEvents.AttemptTakenBack taken) {
        turns.find(taken.workspaceId(), taken.turnId())
                .ifPresentOrElse(
                        turn -> billLost(new ConversationTurnService.LostAttempt(
                                turn, taken.attempt(), taken.admission(), taken.startedAt(), taken.lostAt())),
                        () -> bill(taken.workspaceId(), taken.turnId(), taken.attempt()));
    }

    private void completed(String outcome, @Nullable String detail) {
        meters.counter(
                        AgentMetrics.CONVERSATION_TURN_COMPLETED,
                        "outcome",
                        outcome,
                        "detail",
                        detail == null ? NO_DETAIL : detail)
                .increment();
    }

    /** Records, in the outcome's transaction, the receipts the claims of the turn's last attempt are due. */
    private void receiptsDue(
            ConversationTurn turn,
            @Nullable Set<UUID> shown,
            Set<UUID> unconfirmed,
            ConversationCopyOutcome otherwise,
            String unconfirmedReason,
            String failedReason) {
        Instant attemptStart = turn.getStartedAt();
        if (attemptStart == null) {
            return;
        }
        events.publishEvent(new ConversationReceiptsDue(
                turn.getWorkspaceId(),
                turn.getId(),
                attemptStart,
                // The database clock at this statement: after the turn's lock, which a claim of the attempt shares, or
                // after the turn ended, every claim of the attempt committed before it. The transaction's start can
                // precede a claim. Any repository reads the same clock; this one is already here.
                usage.databaseClock(),
                shown,
                unconfirmed,
                otherwise,
                unconfirmedReason,
                failedReason));
    }

    /**
     * Records a receipt for each conversation copy that the attempt claimed and that has none. A delivered copy names
     * the message whose {@code show_feedback} call showed it. The answer is read as the person each claim is for, whom
     * the claimed feedback stores. A claim whose answer can no longer be read or checked is recorded unconfirmed. A
     * receipt is stored once, so a repeat settles only what is left. A store that refuses a receipt for good leaves its
     * copy claimed, which the feedback shows as unconfirmed; any other failure is thrown, so the publication registry
     * runs this again.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void settle(ConversationReceiptsDue due) {
        long workspaceId = due.workspaceId();
        UUID turnId = due.turnId();
        var claims =
                conversationClaims.unsettledConversationClaims(workspaceId, turnId, due.attemptStart(), due.until());
        if (claims.isEmpty()) {
            return;
        }
        Instant now = turns.databaseNow();
        RuntimeException retry = null;
        var byPerson = claims.stream()
                .collect(Collectors.groupingBy(
                        ConversationClaims.Unsettled::personAccountId, LinkedHashMap::new, Collectors.toList()));
        for (var person : byPerson.entrySet()) {
            var shownIn = answers.shownIn(workspaceId, person.getKey(), turnId);
            for (var unsettled : person.getValue()) {
                CopyWriteFence claim = unsettled.fence();
                ConversationCopyReceipt receipt =
                        shownIn.map(shown -> receipt(due, claim, shown, now)).orElseGet(() -> unverified(turnId, now));
                RuntimeException failure = record(workspaceId, claim, receipt);
                if (failure != null) retry = failure;
            }
        }
        if (retry != null) {
            throw retry;
        }
    }

    private static ConversationCopyReceipt receipt(
            ConversationReceiptsDue due, CopyWriteFence claim, Map<UUID, UUID> shownIn, Instant now) {
        boolean shownByAnswer = shownIn.containsKey(claim.feedbackId());
        // The end recorded the feedback as shown, but the answer no longer shows it, for example after a redaction
        // before this settlement: what the person saw can no longer be checked, which is not "not shown".
        if (!shownByAnswer && due.recordedShown(claim.feedbackId())) return unverified(due.turnId(), now);
        ConversationCopyOutcome settled = due.outcome(claim.feedbackId(), shownByAnswer);
        return new ConversationCopyReceipt(
                due.turnId(),
                settled == ConversationCopyOutcome.DELIVERED ? shownIn.get(claim.feedbackId()) : null,
                settled,
                now,
                switch (settled) {
                    case DELIVERED -> null;
                    case UNCONFIRMED -> due.unconfirmedReason();
                    case FAILED -> due.failedReason();
                });
    }

    private static ConversationCopyReceipt unverified(UUID turnId, Instant now) {
        return new ConversationCopyReceipt(turnId, null, ConversationCopyOutcome.UNCONFIRMED, now, UNVERIFIABLE);
    }

    /**
     * Records the receipt, or returns the failure to try again. A refused delivered receipt means that the answer
     * changed since it was read, for example by a redaction, so the claim is recorded unconfirmed instead.
     */
    private @Nullable RuntimeException record(long workspaceId, CopyWriteFence claim, ConversationCopyReceipt receipt) {
        try {
            conversationClaims.recordConversationReceipt(workspaceId, claim, receipt);
            return null;
        } catch (ResponseStatusException | IllegalArgumentException refused) {
            boolean delivered = receipt.outcome() == ConversationCopyOutcome.DELIVERED;
            // The status or the class: the refusal's text can quote the feedback. A refused delivered receipt is
            // recorded unconfirmed next. Any other refusal leaves the claim unsettled, and every cleanup of its
            // feedback refuses it until an operator acts (person-data-requests.mdx, "The erasure refuses the preview").
            log.warn(
                    delivered
                            ? "Conversation copy receipt refused, recording it unconfirmed: workspaceId={}, turnId={},"
                                    + " feedbackId={}, outcome={}, refusal={}"
                            : "Conversation copy receipt refused for good, the claim stays unsettled: workspaceId={},"
                                    + " turnId={}, feedbackId={}, outcome={}, refusal={}",
                    workspaceId,
                    claim.conversationTurnId(),
                    claim.feedbackId(),
                    receipt.outcome(),
                    refused instanceof ResponseStatusException status
                            ? status.getStatusCode()
                            : refused.getClass().getSimpleName());
            return delivered ? record(workspaceId, claim, unverified(claim.conversationTurnId(), receipt.at())) : null;
        } catch (RuntimeException failure) {
            log.warn(
                    "Conversation copy receipt could not be stored; it is tried again: workspaceId={}, turnId={},"
                            + " failure={}",
                    workspaceId,
                    claim.conversationTurnId(),
                    failure.getClass().getSimpleName());
            return failure;
        }
    }

    /**
     * Records what the attempt's calls cost, from their ledger rows: the calls that ended by now. An attempt that made no
     * call, or a call without a price, records nothing.
     */
    private void bill(long workspaceId, UUID turnId, int attempt) {
        BigDecimal cost = usage.sumAttemptCost(workspaceId, UsageSourceType.CONVERSATION_TURN.name(), turnId, attempt);
        if (cost == null) return;
        DistributionSummary.builder(AgentMetrics.CONVERSATION_TURN_COST)
                .baseUnit("usd")
                .register(meters)
                .record(cost.doubleValue());
    }

    /** Registers both timers at zero, so {@code increase()} also counts the first turn after a start. */
    @PostConstruct
    void registerTimers() {
        firstToken(meters, true);
        firstToken(meters, false);
        duration(meters);
    }

    /** The conversation objective's 10 seconds, with room above it. */
    private static Timer firstToken(MeterRegistry meters, boolean cold) {
        return Timer.builder(AgentMetrics.AGENT_RUN_FIRST_TOKEN)
                .tags("kind", "turn", "start", cold ? "cold" : "warm")
                .serviceLevelObjectives(
                        Duration.ofMillis(500),
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(20),
                        Duration.ofSeconds(30),
                        Duration.ofSeconds(60))
                .register(meters);
    }

    /** An attempt can run for minutes; a percentile histogram stops at 30 seconds. */
    private static Timer duration(MeterRegistry meters) {
        return Timer.builder(AgentMetrics.CONVERSATION_TURN_DURATION)
                .serviceLevelObjectives(
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(2),
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(10),
                        Duration.ofSeconds(20),
                        Duration.ofSeconds(30),
                        Duration.ofMinutes(1),
                        Duration.ofMinutes(2),
                        Duration.ofMinutes(5),
                        Duration.ofMinutes(10))
                .register(meters);
    }
}
