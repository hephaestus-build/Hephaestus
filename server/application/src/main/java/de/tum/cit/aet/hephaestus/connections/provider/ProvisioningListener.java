package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What the module of the work items does for an App installation. Connections decides which workspace an installation
 * is bound to, and binds it. This interface answers which workspace has an organization, creates and shapes the
 * workspace, and follows what the provider reports later.
 */
public interface ProvisioningListener {
    /**
     * The workspace that has the organization, locked in the caller's transaction. One that an earlier uninstall closed
     * reopens, because a new installation asks for it.
     */
    Optional<OrganizationWorkspace> lockForOrganization(long accountId);

    /**
     * Shapes the workspace for the installation in the caller's transaction, before the installation is bound to it:
     * the account name, the repository selection and the organization.
     *
     * @param selection null keeps the workspace's selection
     * @param workspaceId null creates the workspace
     * @param ownerAccountId the owner of a created workspace, or null for the person of a personal account
     * @return the workspace, or empty if the account of a new workspace cannot be stored
     */
    Optional<Long> provision(
            InstallationData installation,
            @Nullable RepositorySelection selection,
            @Nullable Long workspaceId,
            @Nullable Long ownerAccountId);

    /**
     * The provider reported the installation's account and repository selection. The organization is stored also when
     * no workspace uses the installation. Only an active workspace takes the selection.
     */
    void onInstallationReported(InstallationData installation, String repositorySelection);

    /** Closes the workspace that uses the installation. The caller holds the installation. */
    void onInstallationDeleted(long installationId);

    /** Adds the repositories to the installation's workspace. It adds none before the installation is bound. */
    void onRepositoriesAdded(long installationId, List<RepositorySnapshot> repositories);

    void onInstallationSuspended(long installationId);

    /** Releases the provider's pause. It starts no synchronization. */
    void onInstallationResumed(long installationId);

    /** Starts the sync of a resumed workspace after the caller's transaction commits. */
    void onInstallationSyncRequested(long workspaceId);

    record OrganizationWorkspace(long id, boolean purged) {}

    /**
     * Provider-agnostic snapshot of repository metadata from webhook payloads.
     * Contains the minimal information needed to create a Repository entity.
     */
    record RepositorySnapshot(long id, String nameWithOwner, String name, boolean isPrivate, Instant observedAt) {}

    record InstallationData(
            long installationId,
            @Nullable Long accountId,
            @Nullable String accountLogin,
            AccountType accountType,
            @Nullable String avatarUrl,
            List<RepositorySnapshot> repositories) {}

    /** The kind of account that an installation is on. */
    @Schema(name = "GitHubInstallationAccountKind")
    enum AccountType {
        USER,
        ORGANIZATION,
    }
}
