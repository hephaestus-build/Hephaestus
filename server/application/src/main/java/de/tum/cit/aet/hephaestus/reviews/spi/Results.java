package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Whether stored results still stand, asked by a module that is about to store a text that rests on them. */
public interface Results {
    /**
     * Share-locks the workspace's results among {@code resultIds} in id order, until the caller's transaction ends, then
     * reads what each one is. A held result cannot be marked, emptied, ended or deleted before that. Each call reads
     * again, so a repeated or late call answers for its own time. The answer has an entry for each id, and the caller
     * decides which reason counts. It says nothing about the practice, which can have changed since the result. Requires
     * a transaction with READ COMMITTED: a snapshot from before the locks would not show what they waited for.
     */
    Map<UUID, Held> hold(long workspaceId, Collection<UUID> resultIds);

    /**
     * As {@link #hold}, restricted to results linked to this team. A requested result outside the team answers
     * {@link Held.Deleted} without waiting for it. The same lock statement includes the team's results behind
     * {@code problemIds}, and the answer includes those results by result id. The caller still checks the problems.
     * First share-locks the team's submitted versions among {@code versionIds} in id order.
     */
    Map<UUID, Held> holdForTeam(
            long workspaceId,
            UUID teamId,
            Collection<UUID> versionIds,
            Collection<UUID> resultIds,
            Collection<UUID> problemIds);

    /**
     * What a held result is: it stands, or the reason why not. When more than one reason is true, the answer is the first
     * of {@link MarkedIncorrect}, {@link Emptied} and {@link Ended}.
     */
    sealed interface Held {
        /** An ended result can still supply text about earlier work. */
        default boolean hasUnmarkedText() {
            return this instanceof Stands || this instanceof Ended;
        }

        /** Open, with its text, and not marked incorrect. */
        record Stands() implements Held {}

        /** No such result in the scope of the hold. */
        record Deleted() implements Held {}

        /** Marked incorrect. The mark can be removed. */
        record MarkedIncorrect() implements Held {}

        /** The result is still there, but it holds no text. Only a migrated result can lose its text. */
        record Emptied() implements Held {}

        /** Ended for good. */
        record Ended(ResultEndReason reason) implements Held {}
    }
}
