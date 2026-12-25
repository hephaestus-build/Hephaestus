package de.tum.cit.aet.hephaestus.work.scm.domain.repository.events;

/**
 * The tool deleted this repository, so the workspace keeps no words of its work, also if it stopped the repository
 * before. Published after the removal of the monitor, in the same transaction.
 */
public record RepositoryDeletedInToolEvent(long workspaceId, long providerId, long nativeId) {}
