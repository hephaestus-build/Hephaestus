package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Reads the account's app history, including places kept after a purge, inside the caller's owner-bound transaction. */
public interface PersonalConversationQuery {

    /**
     * The generation of the account's own conversation: a deletion from it raises it. Read it before the rows, in the
     * same transaction, so a read never names a newer generation than the rows it returns.
     */
    long scopeEpoch(long account);

    /** The personal place when present, or a kept place, with the bounds of the visible account history. */
    Optional<Place> place(long account);

    List<Turn> activeTurns(long account, UUID place);

    Optional<Turn> turn(long account, UUID request);

    /** Reads up to limit messages before the given sequence, newest first. */
    List<Message> messages(long account, long before, int limit);

    List<Message> messagesForTurn(long account, UUID request);

    record Place(UUID id, long latestSeq, @Nullable Instant lastAnswerAt) {}

    enum Status {
        QUEUED,
        RUNNING,
        ANSWERED,
        STOPPED,
        START_WAIT_EXPIRED,
        ATTEMPTS_EXHAUSTED,
        FAILED
    }

    record Turn(
            UUID id,
            UUID placeId,
            String clientEventId,
            Status status,
            int attempt,
            int maxAttempts,
            Instant openedAt,
            @Nullable Instant settledAt) {}

    /** On an answer, pageContext describes the question it answers. */
    record Message(
            UUID id,
            UUID placeId,
            long seq,
            boolean answer,
            String text,
            @Nullable String pageContext,
            Instant createdAt,
            Turn turn) {}
}
