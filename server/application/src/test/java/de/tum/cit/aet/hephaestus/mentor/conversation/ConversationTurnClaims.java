package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Leases the run of a turn and starts the turn, in one transaction, as the holder of the run does. */
@TestComponent
public class ConversationTurnClaims {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConversationTurnService turns;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;

    ConversationTurnClaims(
            ConversationTurnService turns,
            TransactionTemplate transactions,
            JdbcTemplate jdbc) {
        this.turns = turns;
        this.transactions = transactions;
        this.jdbc = jdbc;
    }

    /** The admission document of an attempt that runs with this model at its admitted price. */
    public static JsonNode admission(ConversationLlmConfig llm) {
        return JSON.valueToTree(Map.of("model", llm.upstreamModelId(), "price", llm.price()));
    }

    /** Starts the oldest queued turn whose conversation has no leased run. */
    public Optional<ConversationTurn> claimNext() {
        return lease("NOT EXISTS (SELECT 1 FROM agent_run l WHERE l.state = 'LEASED'"
                + " AND l.workspace_id = r.workspace_id AND l.concurrency_key = r.concurrency_key)");
    }

    /** Starts this turn. */
    public ConversationTurn claim(ConversationTurn turn) {
        return lease("r.id = ?", turn.getRunId())
                .orElseThrow(() -> new IllegalStateException("The turn's run was not queued, or a stop holds its turn"));
    }

    private Optional<ConversationTurn> lease(String which, Object... args) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var started = jdbc
                    .query(
                            "UPDATE agent_run SET state = 'LEASED', lease_epoch = lease_epoch + 1, hold_reason = NULL,"
                                    + " started_at = COALESCE(started_at, clock_timestamp()),"
                                    + " leased_until = clock_timestamp() + interval '5 minutes'"
                                    + " WHERE id = (SELECT r.id FROM agent_run r WHERE r.kind = 'TURN'"
                                    + " AND r.state = 'QUEUED' AND " + which
                                    + " ORDER BY r.created_at, r.id LIMIT 1 FOR UPDATE SKIP LOCKED)"
                                    + " RETURNING workspace_id, id, lease_epoch",
                            (row, index) -> turns.start(row.getLong(1), row.getObject(2, UUID.class), row.getInt(3)),
                            args)
                    .stream()
                    .findFirst()
                    .flatMap(turn -> turn);
            if (started.isEmpty()) status.setRollbackOnly();
            return started;
        }));
    }

    /**
     * The holder of the turn is gone: the turn returns to the queue for its retry, or fails when its run spent it, and
     * its run moves with it, in one transaction.
     */
    public ConversationTurnService.LostAttempt takeBack(ConversationTurn turn) {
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
