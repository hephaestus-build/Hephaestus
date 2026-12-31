package de.tum.cit.aet.hephaestus.work.activity.overview;

/**
 * What someone did on work in GitHub or GitLab, as every tool of this kind names it. The kind of a merge or a close
 * belongs to the person who did it, and never to the author of the work.
 */
public enum ActivityKind {
    PULL_REQUEST_OPENED,
    PULL_REQUEST_MERGED,
    PULL_REQUEST_CLOSED,
    REVIEW_APPROVED,
    REVIEW_CHANGES_REQUESTED,
    REVIEW_COMMENTED,
    COMMENTED,
    CODE_COMMENTED,
    ISSUE_OPENED,
    ISSUE_CLOSED
}
