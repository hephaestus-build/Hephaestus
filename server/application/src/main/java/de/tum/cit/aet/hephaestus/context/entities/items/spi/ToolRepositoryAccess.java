package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.queries.workspace.MonitoredReadersProof;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What one source-control tool proved about who reads its monitored repositories. Each tool has one bean. It decides
 * nothing: {@link RepositoryReadAccess} asks all of them and applies the rule. A bean answers nothing for a workspace,
 * server or id of another tool. {@link PublicRepositoryVisibility} holds how recent a proof must be.
 */
public interface ToolRepositoryAccess {
    /** The monitors that can reach their repository through the current access of their connection. */
    List<AvailableMonitor> availableMonitors(long workspaceId);

    /**
     * Those of these monitors whose current listing of readers names every one of {@code readers}. A listing counts
     * while its proof stands and is as recent as a public confirmation must be. It names people by the tool's own user
     * id, also people whom Hephaestus does not store.
     *
     * @param monitors the ids of monitors of this workspace
     * @param readers the tool's ids of the users
     */
    Set<Long> listingEveryReader(long workspaceId, long serverId, Collection<Long> monitors, Collection<Long> readers);

    /**
     * Those of these stored repositories where every one of {@code readers} is a collaborator with a role that reads
     * code.
     *
     * @param repositoryIds taken from the repositories that the workspace monitors
     * @param type the kind of the server {@code serverId}
     */
    Set<Long> readByEveryCollaborator(
            Collection<Long> repositoryIds, long serverId, IdentityProviderType type, Set<Long> readers);

    /** The proof of each monitored repository of every workspace, for the operator's gauges. */
    List<MonitoredReadersProof> proofs();

    /**
     * Ends each proof of this connection that an earlier access gave, with its listed readers. A proof of the current
     * access stays, so a repeated or late call changes nothing. Joins the caller's transaction.
     */
    void settleProofs(long workspaceId, long connectionId);

    /**
     * @param id the id of the monitor
     * @param nativeId the tool's id of the repository
     * @param confirmedPublic whether the monitor confirmed the repository public recently
     * @param featureLevelsRequired whether the tool gives access to issues, changes and files apart
     */
    record AvailableMonitor(
            long id,
            long nativeId,
            boolean confirmedPublic,
            long connectionId,
            long generation,
            @Nullable Instant publicAt,
            @Nullable Instant readersAt,
            boolean featureLevelsRequired) {}
}
