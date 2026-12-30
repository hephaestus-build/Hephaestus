package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.organization.GitLabSelectedMembershipProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberConnections;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Whose people can join a workspace: the choice for one connection to a code host, and how many people it reaches. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionMembers {
    private static final Logger log = LoggerFactory.getLogger(ConnectionMembers.class);

    private final MemberConnections memberConnections;
    private final SyncConnections connections;
    private final ActiveConnections active;
    private final RepositorySources repositorySources;
    private final OrganizationRepository organizations;
    private final WorkspaceOrganizationMembershipAdapter roster;
    private final GitProviderRegistry providers;
    private final WorkspaceSyncStates states;
    private final ObjectProvider<GitLabSelectedMembershipProjection> selectedProjects;
    private final SyncStatusService syncs;
    private final TransactionTemplate transactions;

    ConnectionMembersDTO read(long workspaceId, long connectionId) {
        requireCodeHost(workspaceId, connectionId);
        // Asks GitLab for a workspace that follows selected projects, so no transaction is open here.
        var preview = active.findActive(workspaceId, connectionId)
                .flatMap(source -> listed(workspaceId, source))
                .map(people -> memberConnections.preview(workspaceId, people))
                .orElse(null);
        var setting = memberConnections.read(workspaceId, connectionId);
        return new ConnectionMembersDTO(
                setting.enabled(),
                setting.setsRoles(),
                preview == null ? null : preview.listed(),
                preview == null ? null : preview.joining(),
                setting.onlyThroughThis());
    }

    ConnectionMembersDTO change(long workspaceId, long connectionId, boolean enabled, long adminAccountId) {
        requireCodeHost(workspaceId, connectionId);
        boolean changed = Objects.requireNonNull(transactions.execute(status -> {
            boolean stored = memberConnections.change(workspaceId, connectionId, enabled, adminAccountId);
            // Under the workspace row that a disconnect also locks first. A connection that ended can only be turned
            // off.
            if (stored && enabled && requireCodeHost(workspaceId, connectionId).state() != ConnectionState.ACTIVE)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "This connection ended. Reconnect it before you let its people join.");
            return stored;
        }));
        if (changed && enabled) startSync(workspaceId, connectionId, adminAccountId);
        return read(workspaceId, connectionId);
    }

    /** The choice is stored, so a sync that cannot start now does not undo it: the next one lets the people join. */
    private void startSync(long workspaceId, long connectionId, long adminAccountId) {
        try {
            syncs.triggerSync(workspaceId, connectionId, SyncJobType.RECONCILIATION, adminAccountId);
        } catch (RuntimeException e) {
            log.info(
                    "Did not start a sync after people from a connection can join: workspaceId={}, connectionId={}, error={}",
                    workspaceId,
                    connectionId,
                    e.getClass().getSimpleName());
        }
    }

    private SyncConnections.Source requireCodeHost(long workspaceId, long connectionId) {
        return connections
                .findForSync(workspaceId, connectionId)
                .filter(source -> source.kind().family() == IntegrationFamily.SCM)
                .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
    }

    /** The people whom a sync of the connection lets join, or empty while Hephaestus does not know them. */
    private Optional<Collection<PersonIdentity>> listed(long workspaceId, ActiveConnection source) {
        if (source.kind().equals(IntegrationKind.GITLAB)
                && states.followsSelectedOnly(workspaceId, source.connectionId())) {
            var projection = selectedProjects.getIfAvailable();
            if (projection == null) return Optional.empty();
            return WorkReadTarget.withConnection(
                            workspaceId, source.connectionId(), () -> projection.listed(workspaceId))
                    .map(people -> people);
        }
        Long account = source.accountId() == null ? GroupFacts.groupOf(source).orElse(null) : source.accountId();
        Long provider = repositorySources.providerIds(workspaceId).get(source.connectionId());
        if (account == null || provider == null) return Optional.empty();
        List<PersonIdentity> people = organizations
                .findByNativeIdAndProviderId(account, provider)
                .map(Organization::getId)
                .map(organizationId -> providers.actors(roster.grantedUsers(organizationId)).values().stream()
                        .filter(GitProviderRegistry.ActorProfile::human)
                        .map(actor -> new PersonIdentity(actor.providerId(), actor.providerUserKey(), null))
                        .toList())
                .orElse(List.of());
        // An organization has at least the member who connected it, so an empty list was never read.
        return people.isEmpty() ? Optional.empty() : Optional.of(people);
    }
}
