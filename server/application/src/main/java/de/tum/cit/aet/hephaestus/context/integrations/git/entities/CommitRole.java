package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

/** A commit has one author and one committer. Co-authors keep their order in the message. */
public enum CommitRole {
    AUTHOR,
    COMMITTER,
    CO_AUTHOR
}
