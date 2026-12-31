package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/** Whether stored results still stand, asked by a module that is about to store a text that rests on them. */
public interface Results {
    /**
     * Share-locks the workspace's results among {@code resultIds} in id order, until the caller's transaction ends, then
     * reads what each one is. A held result cannot be marked, emptied or deleted before that. A newer result is
     * admitted under its item's lock, so a caller that must exclude one holds that lock. Each call reads again, so a
     * repeated or late call answers for its own time. The answer has an entry for each id, and the caller decides which
     * reason counts. It says nothing about the practice, which can have changed since the result. Requires a
     * transaction with READ COMMITTED: a snapshot from before the locks would not show what they waited for.
     */
    Map<UUID, Held> hold(long workspaceId, Collection<UUID> resultIds);

    /**
     * As {@link #hold}, for a text about a board. It first share-locks the board's versions among {@code versionIds} in
     * id order. The same lock statement includes the results behind {@code problemIds}, and the answer includes those by
     * result id. The caller still checks the problems.
     */
    Map<UUID, Held> holdForBoard(
            long workspaceId, Collection<UUID> versionIds, Collection<UUID> resultIds, Collection<UUID> problemIds);

    /**
     * What a held result is: it stands, or the reason why not. When more than one reason is true, the answer is the first
     * of {@link MarkedIncorrect}, {@link Emptied} and {@link Lapsed}.
     */
    sealed interface Held {
        /** A result that no longer holds can still supply text about earlier work. */
        default boolean hasUnmarkedText() {
            return this instanceof Stands || this instanceof Lapsed;
        }

        /** It says what holds now, with its text, and is not marked incorrect. */
        record Stands() implements Held {}

        /** No such result in the scope of the hold. */
        record Deleted() implements Held {}

        /** Marked incorrect. The mark can be removed. */
        record MarkedIncorrect() implements Held {}

        /** The result is still there, but it holds no text. Only a migrated result can lose its text. */
        record Emptied() implements Held {}

        /**
         * It no longer says what holds. A hold answers {@link NoLongerHolds#NEWER_RESULT} only: a result goes with
         * its work, and whether the work changed is a read of the work, which no lock holds still. Nothing stores the
         * reason, so the answer is of the moment of the call.
         */
        record Lapsed(NoLongerHolds reason) implements Held {}
    }
}
