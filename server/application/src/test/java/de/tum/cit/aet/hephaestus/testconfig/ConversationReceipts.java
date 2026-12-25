package de.tum.cit.aet.hephaestus.testconfig;

import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationReceiptsDue;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Waits for the conversation receipts that a Hephaestus turn's outcome made due. The event publication registry runs them
 * after the outcome commits, on another thread; a failed run stays in the registry until it is resubmitted. Other tests
 * settle turns beside this one, so each question names its turn.
 */
public final class ConversationReceipts {

    private static final String OF_THE_TURN =
            "SELECT count(*) FROM event_publication WHERE event_type = ? AND serialized_event::jsonb ->> 'turnId' = ? AND ";

    private ConversationReceipts() {}

    /** Waits until each receipt of the turn ran, or failed and waits for resubmission. */
    public static void awaitSettled(JdbcTemplate jdbc, UUID turn) {
        await().atMost(Duration.ofSeconds(20))
                .until(() -> count(
                                jdbc,
                                turn,
                                "completion_date IS NULL AND status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')")
                        == 0);
    }

    /** {@link #awaitSettled} for the one turn that claimed the feedback. */
    public static void awaitSettledOf(JdbcTemplate jdbc, UUID feedback) {
        awaitSettled(
                jdbc,
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT conversation_turn_id FROM feedback_copy WHERE feedback_id = ? AND kind = 'CHAT_TURN'",
                        UUID.class,
                        feedback)));
    }

    /** The receipts of the turn that failed and wait for resubmission. */
    public static long failed(JdbcTemplate jdbc, UUID turn) {
        return count(jdbc, turn, "status = 'FAILED'");
    }

    private static long count(JdbcTemplate jdbc, UUID turn, String state) {
        return Objects.requireNonNull(jdbc.queryForObject(
                OF_THE_TURN + state, Long.class, ConversationReceiptsDue.class.getName(), turn.toString()));
    }

    /** Waits until no receipt publication is still to run: each one ran, or failed and waits for resubmission. */
    public static void awaitSettled(JdbcTemplate jdbc) {
        await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofMillis(25))
                .until(() -> pending(jdbc) == 0);
    }

    /** The receipt publications that failed and wait for resubmission. */
    public static int failed(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM event_publication WHERE listener_id LIKE '%ConversationTurnCompletion%'"
                        + " AND status = 'FAILED'",
                Integer.class);
        return count == null ? 0 : count;
    }

    private static int pending(JdbcTemplate jdbc) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM event_publication WHERE listener_id LIKE '%ConversationTurnCompletion%'"
                        + " AND completion_date IS NULL AND status IN ('PUBLISHED', 'PROCESSING', 'RESUBMITTED')",
                Integer.class);
        return count == null ? 0 : count;
    }
}
