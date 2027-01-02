package de.tum.cit.aet.hephaestus.context.entities.items.spi;

/** The parts of a repository whose last read is stored. {@link WorkspaceSyncStates.Part} has those of an account. */
public enum SyncType {
    LABELS,
    MILESTONES,
    ISSUES,
    PULL_REQUESTS,
    COLLABORATORS,
    FULL_REPOSITORY,
}
