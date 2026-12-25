package de.tum.cit.aet.hephaestus.mentor.basis;

public enum SourceKind {
    ENTRY,
    OUTLINE_DOCUMENT,
    REPOSITORY,
    TEAM_EVIDENCE,
    GOAL,
    /** A person who had a role on a work item when the attempt read it. */
    PERSON,
    /** A pull request with a commit that had an unlinked author or co-author. */
    SCM_ITEM,
    WORK_ITEM,
    CHAT_THREAD,
    RESULT,
    FEEDBACK
}
