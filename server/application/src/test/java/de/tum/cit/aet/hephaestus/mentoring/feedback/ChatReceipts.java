package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackIds;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Posted receipts of feedback that a conversation showed. Without a write fence, it is a receipt that the 1.0 upgrade
 * brought from 0.x and that stores words. With one, it is a receipt of a later release and stores no words.
 */
public final class ChatReceipts {
    private ChatReceipts() {}

    public static void insert(
            JdbcTemplate jdbc, Feedback piece, @Nullable String words, @Nullable Instant writeStartedAt) {
        var copy = FeedbackIds.copy(piece.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        var at = Timestamp.from(Objects.requireNonNullElse(piece.getDeliveredAt(), Instant.now()));
        jdbc.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,body,chat_state,chat_write_key,"
                        + "chat_write_started_at,created_at,chat_posted_at) VALUES (?,?,?,'CHAT_TURN',0,?,'POSTED',?,?,?,?)",
                copy,
                piece.getWorkspaceId(),
                piece.getId(),
                words,
                writeStartedAt == null ? null : copy.toString(),
                writeStartedAt == null ? null : Timestamp.from(writeStartedAt),
                at,
                at);
    }
}
