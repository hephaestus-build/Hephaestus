package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Group;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.GroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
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
    private final RepositorySources repositorySources;
    private final WorkspaceRepositoryMonitors monitors;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final RepositorySourceLocks sourceLocks;
    private final SyncRunFence fence;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final ConnectedProjectRepository connected;

    public GitLabOrganizationLinkService(
            WorkspaceRoots workspaces,
            WorkspaceLookup workspaceLookup,
            WorkspaceProviderAccounts providerAccounts,
            OrganizationRepository organizationRepository,
            OrganizationService organizations,
            RepositorySources repositorySources,
            WorkspaceRepositoryMonitors monitors,
            ActiveConnections sources,
            ConnectionLocks locks,
            RepositorySourceLocks sourceLocks,
            SyncRunFence fence,
            GroupRepository groups,
            WorkspaceGroupRepository workspaceGroups,
            ConnectedProjectRepository connected) {
        this.workspaces = workspaces;
        this.workspaceLookup = workspaceLookup;
        this.providerAccounts = providerAccounts;
        this.organizationRepository = organizationRepository;
        this.organizations = organizations;
        this.repositorySources = repositorySources;
        this.monitors = monitors;
        this.sources = sources;
        this.locks = locks;
        this.sourceLocks = sourceLocks;
        this.fence = fence;
        this.groups = groups;
        this.workspaceGroups = workspaceGroups;
        this.connected = connected;
    }

    /**
     * The native ID of the group that the scope's active connection reads; empty without a connection. Only this ID
     * identifies the group: GitLab gives its path to another group once it is free.
     */
    @Transactional(readOnly = true)
    public Optional<Long> connectedGroupId(long scopeId) {
        return activeSource(scopeId).flatMap(GroupFacts::groupOf);
    }

    /** The stored row of a connected group; empty until the group sync stored it. */
    @Transactional(readOnly = true)
    public Optional<Organization> connectedOrganization(long groupId, long providerId) {
        return organizationRepository.findByNativeIdAndProviderId(groupId, providerId);
    }

    /** The scope's active connection, which names the group; empty without one. */
    @Transactional(readOnly = true)
    public Optional<ActiveConnection> connectedGroup(long scopeId) {
        return activeSource(scopeId);
    }

    private Optional<ActiveConnection> activeSource(long scopeId) {
        return ScmReadTarget.active(sources, scopeId, IntegrationKind.GITLAB);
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
        String earlier = sources.findActive(scopeId, fencingToken.connectionId())
                .filter(source -> source.fencingToken().equals(fencingToken))
                .orElseThrow(() -> new ConnectionEndedException(scopeId))
                .accountPath();
        if (path.equals(earlier)) return false;
        // The change locks the workspace row, which comes before the row of the connection.
        workspaces.renameAccount(scopeId, fencingToken.connectionId(), path);
        long groupId = sourceLocks
                .recordGroupPath(scopeId, fencingToken, path)
                .orElseThrow(() -> new ConnectionEndedException(scopeId));
        fence.check();
        Long providerId = ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .orElse(null);
        if (providerId != null) {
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
        if (path == null || providerId == null || repository.getId() == null) {
            return false;
        }
        return activeSource(scopeId)
                .filter(source -> monitors.monitorsOfRepository(scopeId, repository.getId()).stream()
                        .anyMatch(monitor -> monitor.getConnectionId() == source.connectionId()))
                .map(source -> {
                    Organization linked = providerAccounts
                            .organizationId(scopeId, source.connectionId())
                            .flatMap(organizationRepository::findById)
                            .orElse(null);
                    return linked != null ? linked.getLogin() : source.accountPath();
                })
                .filter(groupPath -> path.length() > groupPath.length()
                        && path.charAt(groupPath.length()) == '/'
                        && path.regionMatches(true, 0, groupPath, 0, groupPath.length()))
                .flatMap(groupPath -> writeProviderId(scopeId, groupPath))
                .filter(providerId::equals)
                .isPresent();
    }

    /** As {@link #mayWriteRepository(long, Repository)}, on GitLab's own tables. */
    @Transactional(readOnly = true)
    public boolean mayWriteRepository(long workspaceId, Project project) {
        long providerId = project.getProviderId();
        return activeSource(workspaceId)
                .filter(source -> ScmReadTarget.providerId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                        .filter(connectedProvider -> connectedProvider == providerId)
                        .isPresent())
                .filter(source -> connected
                        .findIdCovering(workspaceId, source.connectionId(), project.getId())
                        .isPresent())
                .flatMap(source -> writtenGroupPath(workspaceId, source, providerId))
                .filter(groupPath -> GitLabProjectAdmission.contains(groupPath, project.getPathWithNamespace()))
                .isPresent();
    }

    /** The path of the group the workspace holds. Without one, the connected path, unless another workspace holds it. */
    private Optional<String> writtenGroupPath(long workspaceId, ActiveConnection source, long providerId) {
        var held = workspaceGroups.findByWorkspaceIdAndConnectionId(workspaceId, source.connectionId());
        if (held.isPresent()) {
            return groups.findById(held.get().getGroupId())
                    .filter(group -> group.getProviderId() == providerId)
                    .map(Group::getFullPath);
        }
        return Optional.ofNullable(source.accountPath())
                .filter(path -> GroupFacts.groupOf(source)
                        .flatMap(nativeId -> groups.findByProviderIdAndNativeId(providerId, nativeId))
                        .flatMap(group -> workspaceGroups.findByGroupId(group.getId()))
                        .isEmpty());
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
        return ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .filter(providerId -> organizationRepository
                        .findByLoginIgnoreCaseAndProviderId(groupPath, providerId)
                        .map(organization -> ownsGroup(scopeId, organization))
                        .orElseGet(() -> activeSource(scopeId)
                                .filter(source -> providerAccounts
                                        .organizationId(scopeId, source.connectionId())
                                        .isEmpty())
                                .map(source -> groupPath.equalsIgnoreCase(source.accountPath()))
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
        if (providerId == null
                || !Optional.of(providerId)
                        .equals(ScmReadTarget.providerId(repositorySources, scopeId, IntegrationKind.GITLAB))) {
            return false;
        }
        return activeSource(scopeId)
                .map(source -> {
                    Organization linked = providerAccounts
                            .organizationId(scopeId, source.connectionId())
                            .flatMap(organizationRepository::findById)
                            .orElse(null);
                    if (linked != null) {
                        return Objects.equals(linked.getId(), organization.getId());
                    }
                    return organization.getLogin().equalsIgnoreCase(source.accountPath())
                            && !providerAccounts.organizationBound(organization.getId());
                })
                .orElse(false);
    }

    @Transactional
    public void link(Workspace workspace) {
        var source = activeSource(workspace.getId()).orElse(null);
        if (source == null) return;
        String login = source.accountPath();
        if (providerAccounts
                        .organizationId(workspace.getId(), source.connectionId())
                        .isPresent()
                || login == null
                || login.isBlank()) {
            return;
        }
        // Another GitLab instance can host the same group path, so only the connected instance's
        // row is linked.
        ScmReadTarget.providerId(repositorySources, workspace.getId(), IntegrationKind.GITLAB)
                .flatMap(providerId -> organizationRepository.findByLoginIgnoreCaseAndProviderId(login, providerId))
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
                            .filter(current -> providerAccounts
                                    .organizationId(current.getId(), source.connectionId())
                                    .isEmpty())
                            .ifPresent(current -> {
                                long workspaceId = current.getId();
                                if (!workspaces.linkOrganization(workspaceId, source.connectionId(), org.getId())) {
                                    log.info(
                                            "Skipped organization link: reason=workspaceTakesNoLink, orgId={},"
                                                    + " workspaceId={}",
                                            org.getId(),
                                            workspaceId);
                                    return;
                                }
                                if (locks.hold(workspaceId, source.fencingToken())
                                        .isEmpty()) {
                                    throw new ConnectionEndedException(workspaceId);
                                }
                                fence.check();
                                log.info(
                                        "Linked organization to workspace: orgId={}, workspaceId={}",
                                        org.getId(),
                                        workspaceId);
                            });
                });
    }
}
