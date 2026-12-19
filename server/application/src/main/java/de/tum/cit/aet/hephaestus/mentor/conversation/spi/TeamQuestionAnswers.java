package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import com.google.errorprone.annotations.CheckReturnValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Takes a member's question in a team review's discussion for an answer. While no bean implements it, nobody would
 * answer, so the question route answers as for an unknown review and stores nothing.
 */
public interface TeamQuestionAnswers {
    /**
     * Opens the one request that answers the question, in the caller's transaction. After any other result the caller
     * stores no question and rolls back.
     *
     * <p>The call comes before the question's words are stored, so the request names the message by its id alone. It can
     * come again for the same message, from a repeat that runs beside the first one, and then opens no second request.
     *
     * <p>An implementation must keep this order, under one lock: first look for the request that this question already
     * has, and only then count the asker's open requests against the limit. A repeat by the same asker is therefore
     * {@link Opening#OPENED}, and never {@link Opening#TOO_MANY}, also when its first request was the last that the
     * limit allows.
     *
     * <p>The caller holds the workspace and the asker's account {@code FOR SHARE}. It locks the team, the asker's
     * membership, the reviewed version and the thread after this call, so an implementation takes none of them. No owner
     * is bound yet.
     */
    @CheckReturnValue
    Opening open(Question question);

    /**
     * What the team can still expect for each of these questions, read in the caller's transaction. A question that has
     * its answer, or that has no request, has no entry.
     */
    Map<UUID, AnswerState> states(long workspaceId, UUID teamId, Collection<UUID> messageIds);

    /**
     * Ends the request that answers the question, in the caller's transaction, before the question's words go. It does
     * nothing when that request is gone or has ended. The lock rule of {@link #open} holds here too, and afterwards the
     * caller takes the asker's membership, the team, the team redaction lock and the message.
     */
    void withdraw(long workspaceId, UUID teamId, UUID messageId, long askerId);

    /** What becomes of a question without an answer. */
    @Schema(name = "TeamQuestionAnswerState")
    enum AnswerState {
        /** An answer can still come. */
        WAITING,
        /** No answer comes. */
        NOT_ANSWERED,
    }

    enum Opening {
        OPENED,
        /** Nothing will answer the question. The asker gets the answer for an unknown review. */
        REFUSED,
        /** The asker waits for too many answers. A current member of the team is told so. */
        TOO_MANY,
    }

    /**
     * A question without its words: they live only in the discussion. The asker could read the review just before the
     * call. The caller proves that they are still a member of the team after it.
     */
    record Question(long workspaceId, UUID teamId, UUID reviewId, UUID threadId, UUID messageId, long askerId) {}
}
