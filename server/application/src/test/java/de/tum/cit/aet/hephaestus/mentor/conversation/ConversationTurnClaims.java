package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Claims the next turn as a worker does, without its admission: the capped claim of the turn's run, then the turn's
 * start, in one transaction ({@code ConversationTurnStarter}).
 */
@TestComponent
public class ConversationTurnClaims {

    private final AgentRuns runs;
    private final ConversationTurnService turns;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final ApplicationContext beans;

    ConversationTurnClaims(
            AgentRuns runs,
            ConversationTurnService turns,
            TransactionTemplate transactions,
            JdbcTemplate jdbc,
            ApplicationContext beans) {
        this.runs = runs;
        this.turns = turns;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.beans = beans;
    }

    /** Starts the next turn that a claim offers, without a cap. */
    public Optional<ConversationTurn> claimNext() {
        return claimNext(Integer.MAX_VALUE);
    }

    /** Starts the next turn that a claim offers while fewer than {@code cap} turns are leased. */
    public Optional<ConversationTurn> claimNext(int cap) {
        return Objects.requireNonNull(transactions.execute(status -> runs.claimCapped(AgentRunKind.TURN, cap)
                .flatMap(lease -> {
                    Optional<ConversationTurn> started = turns.start(lease.workspaceId(), lease.runId(), lease.epoch());
                    if (started.isEmpty()) status.setRollbackOnly();
                    return started;
                })));
    }

    /** Starts this turn, as a claim of its conversation's next run does. */
    public ConversationTurn claim(ConversationTurn turn) {
        ConversationTurn started = claimNextOf(turn.getWorkspaceId(), turn.getConversationId())
                .orElseThrow(() -> new IllegalStateException("The turn's run was not the next of its conversation"));
        if (!started.getId().equals(turn.getId()))
            throw new IllegalStateException("Another turn of the conversation started first");
        return started;
    }

    /** Starts the turn of this conversation that a claim offers next, if any. A turn of another test takes no slot of it. */
    public Optional<ConversationTurn> claimNextOf(Conversation conversation) {
        return claimNextOf(conversation.getWorkspaceId(), conversation.getId());
    }

    private Optional<ConversationTurn> claimNextOf(long workspaceId, UUID conversationId) {
        return Objects.requireNonNull(transactions.execute(status -> AgentRunsFixtures.withoutTurnCap(beans)
                .claimSubject(workspaceId, "conversation:" + conversationId, Set.of(AgentRunKind.TURN))
                .flatMap(lease -> turns.start(lease.workspaceId(), lease.runId(), lease.epoch()))));
    }

    /** The holder of the turn is gone: its run's lease runs out, and the run reaper takes the turn back. */
    public void takeBack(ConversationTurn turn) {
        expireLease(turn);
        AgentRunsFixtures.reaperOf(beans, Objects.requireNonNull(turn.getRunId()))
                .reap();
    }

    /**
     * Takes the turn back as the run reaper does, without billing the lost attempt: the turn returns to the queue for
     * its retry, or fails when its run spent it, and its run moves with it, in one transaction.
     */
    public ConversationTurnService.LostAttempt takeBackUnbilled(ConversationTurn turn) {
        expireLease(turn);
        return Objects.requireNonNull(transactions.execute(status -> {
            ConversationTurn locked =
                    turns.lockByRun(turn.getWorkspaceId(), turn.getRunId()).orElseThrow();
            Integer spent =
                    jdbc.queryForObject("SELECT attempt FROM agent_run WHERE id = ?", Integer.class, turn.getRunId());
            ConversationTurnService.LostAttempt lost = turns.takeBack(locked, Objects.requireNonNull(spent) < 1);
            if (locked.getStatus() == ConversationTurn.Status.QUEUED)
                jdbc.update(
                        "UPDATE agent_run SET state = 'QUEUED', leased_until = NULL, deadline = NULL,"
                                + " attempt = attempt + 1, available_at = clock_timestamp() WHERE id = ?",
                        turn.getRunId());
            else
                jdbc.update(
                        "UPDATE agent_run SET state = 'ENDED', leased_until = NULL, stop_reason = 'ATTEMPTS_EXHAUSTED',"
                                + " attempt = attempt + 1, ended_at = clock_timestamp() WHERE id = ?",
                        turn.getRunId());
            return lost;
        }));
    }

    /** Lets the lease of the turn's run run out, as a holder that is gone does. */
    public void expireLease(ConversationTurn turn) {
        jdbc.update(
                "UPDATE agent_run SET leased_until = ? WHERE id = ? AND state = 'LEASED'",
                Timestamp.from(Instant.now().minusSeconds(1)),
                turn.getRunId());
    }
}
