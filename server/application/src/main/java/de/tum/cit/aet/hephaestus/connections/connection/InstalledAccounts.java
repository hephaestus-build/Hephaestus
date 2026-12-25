package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.CredentialUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The adapter of a tool reports here that an account installed our app. Connection takes the workspace of the account,
 * or creates it, starts the connection, and has Work follow the first repositories. All of it joins the caller's
 * transaction, so an installation has its workspace, connection and repositories, or none of them.
 *
 * <p>The caller holds the copy fence, the person of a personal account and the installation, in this order. The
 * workspace comes after them, then the connection. The repositories are last, because they need the active connection.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class InstalledAccounts {
    private static final Logger log = LoggerFactory.getLogger(InstalledAccounts.class);

    private final AccountWorkspaces accountWorkspaces;
    private final WorkspaceRoots workspaceRoots;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionProvisioning provisioning;
    private final StoredConnectionQuery connections;
    private final SourceProviderNamespaces namespaces;
    private final ConnectedRepositories repositories;

    /**
     * An installation of our app.
     *
     * @param config the settings of its connection
     * @param selection null keeps the workspace's selection
     */
    public record Installation(
            long id,
            ConnectionConfig config,
            InstalledAccount account,
            @Nullable RepositorySelection selection,
            List<FirstRepository> repositories) {}

    /** What the report of an installation led to. */
    public enum Outcome {
        /** The workspace is connected to the installation. */
        CONNECTED,
        /** The account has no workspace, and the adapter allowed no new one. */
        NOT_ALLOWED,
        /** The organization's workspace is purged. */
        PURGED,
        /** An owner deletes the organization's workspace, which would end the new connection too. */
        BEING_DELETED,
        /** The organization's workspace reads the tool with a stored token. An installation does not replace that. */
        KEEPS_TOKEN
    }

    /** @param workspaceId the workspace of the account, or null if it has none that the installation can use */
    public record Result(Outcome outcome, @Nullable Long workspaceId) {}

    /** The workspace of an organization, and whether it reads the tool with a stored token. */
    public record Holder(AccountWorkspaces.State workspace, boolean usesToken) {}

    /**
     * Connects the workspace of the account to the installation.
     *
     * @param workspaceId the workspace that the adapter knows and holds, or null to look for the one of an organization
     * @param newWorkspaceAllowed whether an account without a workspace gets one
     * @param ownerAccountId the owner of a new workspace if a person decided on it, or null for the person of a personal
     *     account
     */
    public Result connect(
            Installation installation,
            @Nullable Long workspaceId,
            boolean newWorkspaceAllowed,
            @Nullable Long ownerAccountId) {
        // The connection takes the copy fence too, and it comes before the workspace.
        namespaces.holdBeforeConnection();
        InstalledAccount account = installation.account();
        Long connected = workspaceId;
        if (connected == null) {
            // A login is not unique, so only the immutable id of the account finds the workspace.
            var holder = organizationId(account).flatMap(accountWorkspaces::lockForOrganization);
            if (holder.isPresent()) {
                var state = holder.get();
                if (state.purged()) return new Result(Outcome.PURGED, state.id());
                if (state.beingDeleted()) return new Result(Outcome.BEING_DELETED, state.id());
                if (usesToken(state.id(), installation.config().kind())) {
                    return new Result(Outcome.KEEPS_TOKEN, state.id());
                }
                connected = state.id();
            }
        }
        boolean created = connected == null;
        if (connected == null) {
            if (!newWorkspaceAllowed) return new Result(Outcome.NOT_ALLOWED, null);
            connected = create(installation, ownerAccountId);
        }
        accountWorkspaces.renameAccount(connected, account.login());
        select(connected, installation.selection());
        provisioning.withInstallation(
                connected, installation.config(), account.login(), "install-bind-" + installation.id());
        repositories.follow(
                installation.id(), account, connected, created && ownerAccountId == null, installation.repositories());
        return new Result(Outcome.CONNECTED, connected);
    }

    /**
     * A person connects the workspace to the installation. {@code connection} stores the connection. The first sync
     * finds the repositories. The caller holds the workspace too.
     */
    public <T> T connectByPerson(Installation installation, long workspaceId, Supplier<T> connection) {
        accountWorkspaces.renameAccount(workspaceId, installation.account().login());
        select(workspaceId, installation.selection());
        T stored = connection.get();
        repositories.follow(installation.id(), installation.account(), workspaceId, false, List.of());
        return stored;
    }

    /**
     * The provider reported the account of the installation and its selection of repositories. A paused workspace takes
     * the selection too. Work stores an organization also when no workspace uses the installation.
     */
    public void update(Installation installation) {
        String providerAccountId = installation.config().providerAccountId();
        connections
                .findInstallationWorkspaceId(installation.id())
                .flatMap(workspaces::findStateForUpdate)
                .filter(workspace -> connections
                        .findActive(workspace.id(), installation.config().kind())
                        .filter(active -> active.config().providerAccountId() != null
                                && active.config().providerAccountId().equals(providerAccountId))
                        .isPresent())
                .ifPresent(workspace -> select(workspace.id(), installation.selection()));
        repositories.follow(installation.id(), installation.account(), null, false, List.of());
    }

    /** The workspace that {@link #connect} would find for the organization now. It locks and changes nothing. */
    @Transactional(readOnly = true)
    public Optional<Holder> findHolder(InstalledAccount account, IntegrationKind kind) {
        return organizationId(account)
                .flatMap(accountWorkspaces::findForOrganization)
                .map(workspace -> new Holder(workspace, usesToken(workspace.id(), kind)));
    }

    private void select(long workspaceId, @Nullable RepositorySelection selection) {
        if (selection != null) workspaceRoots.selectRepositories(workspaceId, selection);
    }

    private Optional<Long> organizationId(InstalledAccount account) {
        return account.type() == AccountType.ORG && account.id() != null
                ? repositories.organizationId(account.providerId(), account.id())
                : Optional.empty();
    }

    private boolean usesToken(long workspaceId, IntegrationKind kind) {
        return connections
                .findActive(workspaceId, kind)
                .filter(active -> active.config().credentialUse() == CredentialUse.PASTED && active.hasCredentials())
                .isPresent();
    }

    private long create(Installation installation, @Nullable Long ownerAccountId) {
        InstalledAccount account = installation.account();
        String login = account.login();
        if (login == null || login.isBlank()) {
            throw new IllegalArgumentException(
                    "Cannot create workspace from installation " + installation.id() + " without accountLogin.");
        }
        PersonIdentity person = account.type() == AccountType.USER && account.id() != null
                ? new PersonIdentity(account.providerId(), Long.toString(account.id()), null)
                : null;
        long workspaceId = accountWorkspaces.create(
                login, account.type(), "install-" + installation.id() + "-" + login, ownerAccountId, person);
        log.info(
                "Created workspace from installation: workspaceId={}, installationId={}, ownerAccountId={}",
                workspaceId,
                installation.id(),
                ownerAccountId);
        return workspaceId;
    }
}
