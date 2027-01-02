package de.tum.cit.aet.hephaestus.mentoring.conversations.basis;

public enum SourceKind {
    ENTRY,
    OUTLINE_DOCUMENT,
    /** A workspace item ID, independent of the adapter's mirror row number. */
    DOCUMENT_ITEM,
    REPOSITORY,
    GOAL,
    /** A person who had a role on a work item when the attempt read it. */
    PERSON,
    /** A pull request with a commit that had an unlinked author or co-author. */
    SCM_ITEM,
    WORK_ITEM,
    CHAT_THREAD,
    CHECK,
    FEEDBACK
}
