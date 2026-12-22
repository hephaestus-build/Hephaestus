package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryAboutToBeDeletedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Workspaces share the row of a mirrored repository, and the last one that stops using it deletes it. In one
 * transaction, a removal calls {@link #lockForRemoval}, removes and flushes its own use, and then calls
 * {@link #deleteIfUnused}.
 */
@Component
@RequiredArgsConstructor
public class UnusedRepositories {
    private static final Logger log = LoggerFactory.getLogger(UnusedRepositories.class);

    private final RepositoryRepository repositories;
    private final RepositoryMonitorSources monitorSources;
    private final ApplicationEventPublisher events;

    /**
     * Two workspaces that stop using a repository at the same time each still see the other's use, and neither deletes
     * it. So each takes this lock before it removes its own use, and the second one counts after the first committed.
     *
     * <p>A caller names all its repositories in one call. It makes that call after its workspace and connection rows,
     * and before the context fence and every item, monitor and repository row. Then a caller that waits here holds
     * nothing that the holder still needs. Nothing but a removal takes this lock, so a provider event never waits for
     * it.
     */
    public void lockForRemoval(Collection<Long> repositoryIds) {
        repositoryIds.stream().distinct().sorted().forEach(repositories::acquireRemovalLock);
    }

    /**
     * Deletes the repository if no workspace monitors it or keeps it indexed. A stopped GitLab project stays indexed
     * until its work is removed. A row of the same name on another provider is neither deleted nor counted.
     */
    public void deleteIfUnused(long repositoryId) {
        long monitorCount = monitorSources.countForRepository(repositoryId);
        if (monitorCount > 0) {
            log.debug(
                    "Skipped repository deletion: reason=stillMonitored, repositoryId={}, monitorCount={}",
                    repositoryId,
                    monitorCount);
            return;
        }
        if (repositories.acquireDeletionClaim(repositoryId).isEmpty()) return;
        // A publisher can claim the source between the fast check and our deletion claim.
        if (monitorSources.countForRepository(repositoryId) > 0) return;
        if (repositories.isIndexedByAnyWorkspace(repositoryId)) {
            log.debug("Skipped repository deletion: reason=stillIndexed, repositoryId={}", repositoryId);
            return;
        }
        repositories.findById(repositoryId).ifPresent(repository -> {
            events.publishEvent(new RepositoryAboutToBeDeletedEvent(repositoryId));
            repositories.delete(repository);
            log.debug("Deleted orphaned repository: repositoryId={}", repositoryId);
        });
    }
}
