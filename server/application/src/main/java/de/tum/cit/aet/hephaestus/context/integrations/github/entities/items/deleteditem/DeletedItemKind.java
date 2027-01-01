package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.deleteditem;

/** The ID sequences of GitHub: a comment and a review comment can have the same ID. GitHub deletes no pull request. */
public enum DeletedItemKind {
    ISSUE,
    COMMENT,
    REVIEW_COMMENT,
}
