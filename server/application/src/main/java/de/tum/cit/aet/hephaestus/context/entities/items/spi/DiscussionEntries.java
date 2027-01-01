package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Set;

/**
 * Which of the requested entries still exist: a comment or review on this item, a linked issue in a repository of
 * the workspace, or a message of this thread. It does not check that the link itself remains. A review item uses its
 * parent pull request.
 */
public interface DiscussionEntries {
    enum Kind {
        ISSUE_COMMENT,
        INLINE_COMMENT,
        REVIEW_DECISION,
        LINKED_ISSUE,
        MESSAGE
    }

    /** The provider's native ID, except for a linked issue and a message, which have their mirror row ID. */
    record Entry(Kind kind, long id) {}

    /** The kinds of work whose discussion this tool stores. */
    Set<ItemKind> kinds();

    /**
     * A comment with null, empty or whitespace-only text counts as removed. A message can have no words.
     * For reviews and linked issues only existence matters. An approval or issue can have no text.
     */
    Set<Entry> present(ItemRef item, Set<Entry> requested);
}
