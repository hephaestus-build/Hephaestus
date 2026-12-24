package de.tum.cit.aet.hephaestus.work.scm.domain.repository.events;

import java.util.List;

/**
 * The tool deleted these repositories while the workspace monitored them, so it keeps no words of their work. Published in
 * the transaction that removes the monitor.
 */
public record RepositoryDeletedInToolEvent(long workspaceId, List<Long> repositoryIds) {
    public RepositoryDeletedInToolEvent {
        repositoryIds = List.copyOf(repositoryIds);
    }
}
