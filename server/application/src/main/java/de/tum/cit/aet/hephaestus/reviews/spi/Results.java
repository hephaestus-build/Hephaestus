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
     * What a held result is: it stands, or the reason why not. When more than one reason is true, the answer is the first
     * of {@link MarkedIncorrect}, {@link Emptied} and {@link Ended}.
     */
    sealed interface Held {
        /** Open, with its text, and not marked incorrect. */
        record Stands() implements Held {}

        /** The workspace has no such result. */
        record Deleted() implements Held {}

        /** Marked incorrect. The mark can be removed. */
        record MarkedIncorrect() implements Held {}

        /** The result is still there, but it holds no text. Only a migrated result can lose its text. */
        record Emptied() implements Held {}

        /** Ended for good. */
        record Ended(ResultEndReason reason) implements Held {}
    }
}
