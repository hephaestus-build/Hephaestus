package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.RepositoryConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ScmMirrorErasedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRootErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases one connection or the entire workspace on purge. Other connections can use the same repositories
 * and teams in this workspace or another one. The event evidence copied from the mirror goes first through {@link
 * ScmMirrorErasedEvent}; operational audit and instance-global identity rows are retained. Reviews erases the results
 * derived from the work.
 */
@Component
public class ScmWorkspaceContentEraser implements ConnectionDataErasure {

    private static final Logger log = LoggerFactory.getLogger(ScmWorkspaceContentEraser.class);

    private final WorkspaceRoots.Organizations links;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceMirrorSources sources;
    private final RepositoryMonitors monitors;
    private final RepositoryConnections settings;
    private final UnusedRepositories unusedRepositories;
    private final List<ToolRootErasure> rootErasures;

    private final ApplicationEventPublisher eventPublisher;
    private final ConversationContextLocks context;

    public ScmWorkspaceContentEraser(
            WorkspaceRoots.Organizations links,
            WorkspaceLocks workspaceLocks,
            WorkspaceMirrorSources sources,
            RepositoryMonitors monitors,
            RepositoryConnections settings,
            UnusedRepositories unusedRepositories,
            List<ToolRootErasure> rootErasures,
            ApplicationEventPublisher eventPublisher,
            ConversationContextLocks context) {
        this.links = links;
        this.workspaceLocks = workspaceLocks;
        this.sources = sources;
        this.monitors = monitors;
        this.settings = settings;
        this.unusedRepositories = unusedRepositories;
        this.rootErasures = rootErasures;
        this.eventPublisher = eventPublisher;
        this.context = context;
    }

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() == IntegrationFamily.SCM;
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.WORK, Erased.REPOSITORIES, Erased.TEAMS, Erased.ACTIVITY);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of(Kept.SHARED_WORK);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        unusedRepositories.lockForRemoval(repositoryIds(ref.workspaceId(), ref.connectionId()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        eraseMirror(ref.workspaceId(), ref.connectionId());
        return ErasureProgress.DONE;
    }

    /**
     * Irreversibly erases the workspace's SCM mirror. Idempotent: an already-erased (or
     * never-populated) workspace deletes 0 rows and completes normally.
     *
     * @param workspaceId the tenant whose SCM mirror is erased
     */
    @Transactional
    public void eraseWorkspaceScmMirror(long workspaceId) {
        eraseMirror(workspaceId, null);
    }

    private void eraseMirror(long workspaceId, @Nullable Long connectionId) {
        // Locked first: a withdrawal of this workspace holds the row while it waits for a removal lock, and the
        // organization link below needs the row.
        if (workspaceLocks.lock(workspaceId).filter(row -> !row.personal()).isEmpty()) {
            log.debug("Skipped SCM mirror erase: reason=workspaceNotFound, workspaceId={}", workspaceId);
            return;
        }

        List<Long> repositoryIds = repositoryIds(workspaceId, connectionId);
        unusedRepositories.lockForRemoval(repositoryIds);
        context.exclude(List.of(workspaceId));

        // A stored link can outlive the membership connection, so every link of the connection is released.
        List<Long> releasedRoots = links.release(workspaceId, connectionId);
        List<ToolRootErasure.Step> roots = rootErasures.stream()
                .map(tool -> tool.begin(workspaceId, connectionId, releasedRoots, repositoryIds))
                .toList();

        // Deleting the monitors waits for indexers that hold FOR KEY SHARE. Only then can the
        // listeners see and retire the items and evidence those transactions committed.
        monitors.clear(workspaceId, connectionId);
        if (connectionId == null) settings.deleteBoundRows(workspaceId);
        else settings.erase(workspaceId, connectionId);
        eventPublisher.publishEvent(new ScmMirrorErasedEvent(workspaceId, connectionId, repositoryIds));

        int erased = 0;
        int shared = 0;
        for (Long repositoryId : repositoryIds) {
            if (unusedRepositories.deleteIfUnused(repositoryId)) {
                erased++;
            } else {
                shared++;
            }
        }

        List<Long> remaining = connectionId == null ? List.of() : repositoryIds(workspaceId, null);
        int rootsErased =
                roots.stream().mapToInt(step -> step.finish(remaining)).sum();

        log.info(
                "scm.audit: mirror erase — actorAccountId={}, workspaceId={}, erasedRepositories={},"
                        + " sharedRepositoriesSkipped={}, erasedTeamsAndGroups={}",
                SecurityUtils.getCurrentAccountId().map(id -> "account " + id).orElse("system"),
                workspaceId,
                erased,
                shared,
                rootsErased);
    }

    /** A stopped repository has no monitor. Its work still lies in the workspace, so a purge includes it. */
    List<Long> repositoryIds(long workspaceId, @Nullable Long connectionId) {
        return Stream.concat(
                        monitors.removalRepositoryIds(workspaceId, connectionId).stream(),
                        sources.repositoryIds(workspaceId, connectionId).stream())
                .distinct()
                .sorted()
                .toList();
    }
}
