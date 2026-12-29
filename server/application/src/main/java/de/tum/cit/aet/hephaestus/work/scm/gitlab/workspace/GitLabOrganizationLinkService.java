package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GitLabOrganizationLinkService {

    private static final Logger log = LoggerFactory.getLogger(GitLabOrganizationLinkService.class);

    private final WorkspaceRoots workspaces;

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceProviderAccounts providerAccounts;
    private final OrganizationRepository organizationRepository;
    private final OrganizationService organizations;
    private final WorkspaceActorSelector actorSelector;
    private final WorkspaceRepositoryMonitors monitors;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;

    public GitLabOrganizationLinkService(
            WorkspaceRoots workspaces,
            WorkspaceLookup workspaceLookup,
            WorkspaceProviderAccounts providerAccounts,
            OrganizationRepository organizationRepository,
            OrganizationService organizations,
            WorkspaceActorSelector actorSelector,
            WorkspaceRepositoryMonitors monitors,
            ActiveConnections sources,
            ConnectionLocks locks,
            SyncRunFence fence) {
        this.workspaces = workspaces;
        this.workspaceLookup = workspaceLookup;
        this.providerAccounts = providerAccounts;
        this.organizationRepository = organizationRepository;
        this.organizations = organizations;
        this.actorSelector = actorSelector;
        this.monitors = monitors;
        this.sources = sources;
        this.locks = locks;
        this.fence = fence;
    }

    /**
     * The native ID of the group that the scope's active connection reads; empty without a connection. Only this ID
     * identifies the group: GitLab gives its path to another group once it is free.
     */
    @Transactional(readOnly = true)
    public Optional<Long> connectedGroupId(long scopeId) {
        return sources.findActive(scopeId, IntegrationKind.GITLAB).flatMap(GroupFacts::groupOf);
    }

    /** The stored row of a connected group; empty until the group sync stored it. */
    @Transactional(readOnly = true)
    public Optional<Organization> connectedOrganization(long groupId, long providerId) {
        return organizationRepository.findByNativeIdAndProviderId(groupId, providerId);
    }

    /** The scope's active connection, which names the group; empty without one. */
    @Transactional(readOnly = true)
    public Optional<ActiveConnection> connectedGroup(long scopeId) {
        return sources.findActive(scopeId, IntegrationKind.GITLAB);
    }

    /**
     * Stores the path that GitLab reported for the connected group, read with {@code fencingToken}, for the workspace
     * and the group at once.
     *
     * @return whether another path was stored before
     * @throws ConnectionEndedException when the connection ended or its token was replaced since the read
     */
    @Transactional
    public boolean storeGroupPath(long scopeId, ConnectionFencingToken fencingToken, String path) {
        String earlier = providerAccounts
                .providerAccount(scopeId)
                .map(WorkspaceProviderAccounts.ProviderAccount::accountLogin)
                .orElse(null);
        if (path.equals(earlier)) return false;
        // The change locks the workspace row, which comes before the row of the connection.
        workspaces.renameAccount(scopeId, path);
        if (!locks.share(scopeId, fencingToken)) throw new ConnectionEndedException(scopeId);
        fence.check();
        Long groupId = sources.findActive(scopeId, IntegrationKind.GITLAB)
                .flatMap(GroupFacts::groupOf)
                .orElse(null);
        Long providerId = actorSelector.connectedProviderId(scopeId).orElse(null);
        if (groupId != null && providerId != null) {
            organizations.upsertIdentity(groupId, path, providerId);
        }
        return true;
    }

    /**
     * Whether this scope may apply a destructive diff to a shared repository's rows: it monitors the repository,
     * which lies inside the group it may write per {@link #groupWriteProviderId}. Callers check again inside the write,
     * since a listing can outlast a monitor, a connection or a link.
     */
    @Transactional(readOnly = true)
    public boolean mayWriteRepository(long scopeId, Repository repository) {
        String path = repository.getNameWithOwner();
        Long providerId = repository.getProviderId();
        if (path == null || providerId == null || !monitors(scopeId, repository)) {
            return false;
        }
        return workspaceLookup
                .find(scopeId)
                .map(workspace -> {
                    Organization linked = workspace.getOrganizationId() == null
                            ? null
                            : organizationRepository
                                    .findById(workspace.getOrganizationId())
                                    .orElse(null);
                    return linked != null ? linked.getLogin() : workspace.getAccountLogin();
                })
                .filter(groupPath -> path.length() > groupPath.length()
                        && path.charAt(groupPath.length()) == '/'
                        && path.regionMatches(true, 0, groupPath, 0, groupPath.length()))
                .flatMap(groupPath -> writeProviderId(scopeId, groupPath))
                .filter(providerId::equals)
                .isPresent();
    }

    /** A monitor identifies the project by its provider ID. */
    private boolean monitors(long scopeId, Repository repository) {
        return !monitors.monitorsOf(scopeId, repository.getNativeId()).isEmpty();
    }

    /**
     * The connected instance under which this scope writes the group at {@code groupPath}, while it may per
     * {@link #mayWriteGroup} or the group is not synced yet and is this unlinked workspace's own; empty otherwise.
     */
    @Transactional(readOnly = true)
    public Optional<Long> groupWriteProviderId(long scopeId, String groupPath) {
        return writeProviderId(scopeId, groupPath);
    }

    private Optional<Long> writeProviderId(long scopeId, String groupPath) {
        return actorSelector
                .connectedProviderId(scopeId)
                .filter(providerId -> organizationRepository
                        .findByLoginIgnoreCaseAndProviderId(groupPath, providerId)
                        .map(organization -> ownsGroup(scopeId, organization))
                        .orElseGet(() -> workspaceLookup
                                .find(scopeId)
                                .filter(workspace -> workspace.getOrganizationId() == null)
                                .map(workspace -> groupPath.equalsIgnoreCase(workspace.getAccountLogin()))
                                .orElse(false)));
    }

    /**
     * Whether a scope may write an organization's roster and teams: it is connected to the organization's instance
     * and linked to it, or unlinked at its path while no other workspace is. Another workspace on the same group reads
     * it with its own, possibly narrower, credentials, and what those miss proves nothing.
     */
    @Transactional(readOnly = true)
    public boolean mayWriteGroup(long scopeId, Organization organization) {
        return ownsGroup(scopeId, organization);
    }

    private boolean ownsGroup(long scopeId, Organization organization) {
        Long providerId = organization.getProviderId();
        if (providerId == null || !Optional.of(providerId).equals(actorSelector.connectedProviderId(scopeId))) {
            return false;
        }
        return workspaceLookup
                .find(scopeId)
                .map(workspace -> {
                    Organization linked = workspace.getOrganizationId() == null
                            ? null
                            : organizationRepository
                                    .findById(workspace.getOrganizationId())
                                    .orElse(null);
                    if (linked != null) {
                        return Objects.equals(linked.getId(), organization.getId());
                    }
                    return organization.getLogin().equalsIgnoreCase(workspace.getAccountLogin())
                            && !providerAccounts.organizationBound(organization.getId());
                })
                .orElse(false);
    }

    @Transactional
    public void link(Workspace workspace) {
        if (workspace.getOrganizationId() != null
                || workspace.getAccountLogin() == null
                || workspace.getAccountLogin().isBlank()) {
            return;
        }
        // Another GitLab instance can host the same group path, so only the connected instance's
        // row is linked.
        actorSelector
                .connectedProviderId(workspace.getId())
                .flatMap(providerId -> organizationRepository.findByLoginIgnoreCaseAndProviderId(
                        workspace.getAccountLogin(), providerId))
                .ifPresent(org -> {
                    if (providerAccounts.organizationBound(org.getId())
                            && !providerAccounts.bindsOrganization(workspace.getId(), org.getId())) {
                        log.warn(
                                "Organization already linked to another workspace: orgId={}, workspaceId={}",
                                org.getId(),
                                workspace.getId());
                        return;
                    }
                    workspaceLookup
                            .find(workspace.getId())
                            .filter(current -> current.getOrganizationId() == null)
                            .ifPresent(current -> {
                                long workspaceId = current.getId();
                                if (!workspaces.linkOrganization(workspaceId, org.getId())) {
                                    log.info(
                                            "Skipped organization link: reason=workspaceTakesNoLink, orgId={},"
                                                    + " workspaceId={}",
                                            org.getId(),
                                            workspaceId);
                                    return;
                                }
                                if (locks.holdActive(workspaceId, IntegrationKind.GITLAB)
                                        .isEmpty()) {
                                    throw new ConnectionEndedException(workspaceId);
                                }
                                fence.check();
                                workspace.setOrganizationId(org.getId());
                                log.info(
                                        "Linked organization to workspace: orgId={}, workspaceId={}",
                                        org.getId(),
                                        workspaceId);
                            });
                });
    }
}
