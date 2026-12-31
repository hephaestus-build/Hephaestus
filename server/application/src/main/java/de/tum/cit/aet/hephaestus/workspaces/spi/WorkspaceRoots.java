package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The tenant root as providers bind and shape it. Each command joins the caller's transaction and locks the
 * workspace row. Only the workspace module changes the row.
 */
public interface WorkspaceRoots {
    /** The exclusive links between organizations and workspaces, also while a workspace is closed. */
    interface OrganizationLinks {
        Optional<Long> workspaceOf(long organizationId);

        /** The organization of each workspace through the given connection, by workspace. */
        Map<Long, Long> linked(Map<Long, Long> connectionsByWorkspace);

        /** The organizations of all connections of the workspace. */
        List<Long> linkedTo(long workspaceId);

        /** @return whether the workspace has this organization through this connection afterwards */
        boolean link(long workspaceId, long connectionId, long organizationId);

        void unlink(long workspaceId, long connectionId);

        /** Releases the stored links under the workspace lock. A purge includes unassigned reservations. */
        List<Long> release(long workspaceId, @Nullable Long connectionId);
    }

    /**
     * The links that one tool stores. Each tool has one bean. It answers nothing, and changes nothing, for a connection
     * or organization of another tool. Callers ask all of them through {@link Organizations}.
     */
    interface ToolOrganizations extends OrganizationLinks {}

    /** The links of all tools. */
    interface Organizations extends OrganizationLinks {
        default Optional<Long> organizationOf(long workspaceId, @Nullable Long connectionId) {
            if (connectionId == null) return Optional.empty();
            return Optional.ofNullable(linked(Map.of(workspaceId, connectionId)).get(workspaceId));
        }

        default Optional<Long> organizationOf(Workspace workspace) {
            return organizationOf(workspace.getId(), workspace.getMembershipConnectionId());
        }
    }

    /**
     * Locks the workspace for a new connection attempt. A suspension permits repair, a purge ends all attempts. A
     * workspace that an owner deletes is refused too: the deletion would end the connection and remove it at the provider.
     *
     * @throws de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException if the workspace is purged or is being
     *     deleted
     */
    LockedRoot beginConnection(long workspaceId);

    record LockedRoot(@Nullable AccountType accountType) {}

    /** Designates the organization's connection while the creator holds the new workspace. */
    void designateRoster(long workspaceId, long connectionId);

    void renameAccount(long workspaceId, long connectionId, String accountLogin);

    /**
     * Links the organization to a workspace that has none, if {@link #beginConnection} takes that workspace. So a
     * suspended workspace gets its link too.
     *
     * @return whether the workspace has this organization afterwards
     */
    boolean linkOrganization(long workspaceId, long connectionId, long organizationId);

    /** Unbinds the organization and writes it at once, so a following count of its workspaces sees it. */
    void unlinkOrganization(long workspaceId);
}
