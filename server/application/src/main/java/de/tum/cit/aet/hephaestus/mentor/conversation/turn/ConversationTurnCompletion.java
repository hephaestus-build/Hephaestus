package de.tum.cit.aet.hephaestus.mentor.conversation.turn;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnProgress;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationObservations;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.modulith.NamedInterface;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Ends a conversation turn and records its usage. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "conversation-turn")
public class ConversationTurnCompletion {

    private static final Logger log = LoggerFactory.getLogger(ConversationTurnCompletion.class);

    public static final String COULD_NOT_START = "Hephaestus could not start. Try again in a moment.";

    public static final String TOOK_TOO_LONG = "Hephaestus took too long to reply and stopped. Try again.";

    /** A turn that may no longer go on (ADR 0134). It names no cause: some causes are private to one person. */
    public static final String ACCESS_CHANGED =
            "Something changed while Hephaestus replied, so it stopped. Ask again to see if it can answer now.";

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
    private final RunModelUsage usage;
    private final MeterRegistry meters;
    private final Clock clock;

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
     */
    public record Ending(
            ConversationTurn.Status outcome,
            List<JsonNode> entries,
            @Nullable String error,
            @Nullable String cause,
            @Nullable ModelCallFailure lastFailedCall) {}

    /**
     * Ends the attempt, bills it, and records and logs why a failed attempt failed.
     */
    @Transactional
    public ConversationTurn end(long workspaceId, UUID turnId, int epoch, UUID runId, Ending ending) {
        return finished(
                turns.end(
                        workspaceId,
                        turnId,
                        epoch,
                        runId,
                        new ConversationTurnService.Ending(ending.outcome(), ending.entries(), ending.error())),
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
        return finished(turns.endWithoutHolder(locked, ending.outcome(), ending.error()), attempt, ending);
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

    private enum SilenceReason {
        SILENT_MODE
    }

    @Transactional
    public void recordSilenced(long workspaceId, UUID turnId) {
        if (evaluation != null)
            evaluation.record(new EvaluationObservations.Silence(workspaceId, turnId, SilenceReason.SILENT_MODE));
    }

    /**
     * Bills an attempt whose run lost its holder ({@link ConversationTurnService#takeBack(ConversationTurn, boolean)}) or that was
     * taken back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void billLostAttempt(ConversationTurnService.LostAttempt lost) {
        billLost(lost);
    }

    private void billLost(ConversationTurnService.LostAttempt lost) {
        ConversationTurn turn = lost.turn();
        long workspaceId = turn.getWorkspaceId();
        UUID turnId = turn.getId();
        bill(workspaceId, turnId, lost.attempt());
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM
                && turn.getStatus() == ConversationTurn.Status.QUEUED) {
            meters.counter(AgentMetrics.CONVERSATION_TURN_RETRIED).increment();
        }
        if (turn.getSurface() != ConversationTurn.Surface.SYSTEM) completed("lease_expired", null);
    }

    /**
     * Bills an attempt that the ledger took back ({@link ConversationTurnService#requeueRunning}). If usage rows still name the turn, their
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

    /**
     * Records what the attempt's calls cost, from their ledger rows: the calls that ended by now. An attempt that made no
     * call, or a call without a price, records nothing.
     */
    private void bill(long workspaceId, UUID turnId, int attempt) {
        BigDecimal cost = usage.turnAttemptCost(workspaceId, turnId, attempt);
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
