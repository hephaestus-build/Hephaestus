package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Collection;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspaces share the row of a mirrored repository, and the last one that stops using it deletes it. In one
 * transaction, a removal calls {@link #lockForRemoval}, removes and flushes its own use, and then calls
 * {@link #deleteIfUnused}.
 */
@Component
@RequiredArgsConstructor
public class UnusedRepositories {
    private static final Logger log = LoggerFactory.getLogger(UnusedRepositories.class);

    private final RepositoryMonitors monitors;
    private final ScmItemQueryRepository items;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Two workspaces that stop using a repository at the same time each still see the other's use, and neither deletes
     * it. So each takes this lock before it removes its own use, and the second one counts after the first committed.
     *
     * <p>A caller names all its repositories in one call. It makes that call after its workspace and connection rows,
     * and before the context fence and every item, monitor and repository row. Then a caller that waits here holds
     * nothing that the holder still needs. Nothing but a removal takes this lock, so a provider event never waits for
     * it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRemoval(Collection<Long> repositoryIds) {
        repositoryIds.stream().distinct().sorted().forEach(this::lock);
    }

    private void lock(long repositoryId) {
        Objects.requireNonNull(entityManager)
                .createNativeQuery("SELECT count(pg_advisory_xact_lock(hashtextextended("
                        + "'repository-removal:' || CAST(:repositoryId AS text), 0)))")
                .setParameter("repositoryId", repositoryId)
                .getSingleResult();
    }

    /**
     * Deletes the repository if no workspace monitors it or keeps it indexed. A stopped GitLab project stays indexed
     * until its work is removed. A row of the same name on another provider is neither deleted nor counted.
     *
     * @return whether the repository is gone
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean deleteIfUnused(long repositoryId) {
        long monitorCount = monitors.countForRepository(repositoryId);
        if (monitorCount > 0) {
            log.debug(
                    "Skipped repository deletion: reason=stillMonitored, repositoryId={}, monitorCount={}",
                    repositoryId,
                    monitorCount);
            return false;
        }
        if (!monitors.claimForDeletion(repositoryId)) return true;
        // A publisher can claim the source between the fast check and our deletion claim.
        if (monitors.countForRepository(repositoryId) > 0) return false;
        if (!items.workspaces(new Long[]{repositoryId}).isEmpty()) {
            log.debug("Skipped repository deletion: reason=stillIndexed, repositoryId={}", repositoryId);
            return false;
        }
        monitors.delete(repositoryId);
        log.debug("Deleted orphaned repository: repositoryId={}", repositoryId);
        return true;
    }
}
