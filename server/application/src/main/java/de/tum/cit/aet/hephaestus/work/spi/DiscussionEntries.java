package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Set;
import java.util.function.Supplier;

/**
 * Which of the requested entries still exist: a comment or review on this item, a linked issue in a repository of
 * the workspace. It does not check that the link itself remains. A review item uses its parent pull request.
 */
public interface DiscussionEntries {
    enum Kind {
        ISSUE_COMMENT,
        INLINE_COMMENT,
        REVIEW_DECISION,
        LINKED_ISSUE
    }

    /** The provider's native ID, except for a linked issue, whose mirror row ID is its item.source_id. */
    record Entry(Kind kind, long id) {}

    /**
     * An issue comment or inline comment with null, empty or whitespace-only text counts as removed.
     * For reviews and linked issues only existence matters. An approval or issue can have no text.
     */
    Set<Entry> present(ItemRef item, Set<Entry> requested);

    /** A new record of what a capture includes. */
    Recording record();

    /** The entries and repositories that a capture included, by the IDs that the captured text does not hold. */
    interface Recording {
        /** Runs the capture on this thread and records what it includes. */
        <T> T during(Supplier<T> capture);

        Set<Entry> entries();

        /** The source repositories, by their mirror row IDs. */
        Set<Long> repositories();
    }
}
