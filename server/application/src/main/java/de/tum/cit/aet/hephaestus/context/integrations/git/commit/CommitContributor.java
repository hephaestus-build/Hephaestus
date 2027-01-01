package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

/** A commit has one author and one committer. Co-authors keep their order in the message. */
public enum CommitContributor {
    AUTHOR,
    COMMITTER,
    CO_AUTHOR
}
