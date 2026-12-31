package de.tum.cit.aet.hephaestus.work.integrations.github.deleteditem;

/** The ID sequences of the providers: a comment and a review comment on GitHub can have the same number. */
public enum DeletedItemKind {
    ISSUE,
    /** GitLab numbers issues and merge requests in two sequences. GitHub deletes no pull request. */
    MERGE_REQUEST,
    COMMENT,
    REVIEW_COMMENT,
    /** GitLab numbers comments and diff notes in one sequence. */
    NOTE,
}
