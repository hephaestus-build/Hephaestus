package de.tum.cit.aet.hephaestus.context.connections.contract;

/**
 * Which projects of its group a GitLab workspace follows. GitLab has no such choice of its own. The installation of the
 * GitHub App says which repositories a GitHub workspace follows, so that workspace needs no choice here.
 */
public enum RepositorySelection {
    /** Every project of the group, also a later one. */
    ALL,

    /** Only the projects that an admin named. */
    SELECTED
}
