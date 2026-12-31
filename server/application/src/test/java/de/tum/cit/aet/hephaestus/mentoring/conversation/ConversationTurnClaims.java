package de.tum.cit.aet.hephaestus.mentoring.conversation;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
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
    private final ConversationBasis basis;

    ConversationTurnClaims(
            ConversationTurnService turns,
            TransactionTemplate transactions,
            JdbcTemplate jdbc,
            ConversationBasis basis) {
        this.turns = turns;
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.basis = basis;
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
                .orElseThrow(
                        () -> new IllegalStateException("The turn's run was not queued, or a stop holds its turn"));
    }

    /**
     * Binds what an attempt of an earlier release read to its basis: its question, and each message before it that is not
     * erased, that has known sources and that the surface of the turn can read.
     *
     * @return the text of the question, as the attempt stored it
     */
    public String read(ConversationTurn turn) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var question = jdbc.queryForMap(
                    "SELECT q.id, q.text, t.basis_id FROM conversation_turn t JOIN conversation_entry q"
                            + " ON q.workspace_id = t.workspace_id AND q.turn_id = t.id AND q.kind = 'USER'"
                            + " WHERE t.workspace_id = ? AND t.id = ? ORDER BY q.seq LIMIT 1",
                    turn.getWorkspaceId(),
                    turn.getId());
            var read = new ArrayList<UUID>(jdbc
                    .queryForList(
                            "SELECT e.id FROM conversation c JOIN conversation_entry e ON e.workspace_id = c.workspace_id"
                                    + " LEFT JOIN conversation_entry parent ON parent.id = c.parent_entry_id"
                                    + " WHERE c.workspace_id = ? AND c.id = ? AND e.redacted_at IS NULL"
                                    + " AND (e.kind = 'USER' OR e.basis_id IS NOT NULL)"
                                    + " AND e.turn_id IS DISTINCT FROM ? AND (? OR e.surface = ?)"
                                    + " AND (e.conversation_id = c.id"
                                    + " OR (e.conversation_id = c.parent_conversation_id AND e.seq <= parent.seq))",
                            UUID.class,
                            turn.getWorkspaceId(),
                            turn.getConversationId(),
                            turn.getId(),
                            turn.getSurface().readsEverySurface(),
                            turn.getSurface().entrySurface().name())
                    .stream()
                    .map(Objects::requireNonNull)
                    .toList());
            read.add((UUID) Objects.requireNonNull(question.get("id")));
            basis.bind(turn.getWorkspaceId(), (UUID) Objects.requireNonNull(question.get("basis_id")), read);
            return (String) Objects.requireNonNull(question.get("text"));
        }));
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
