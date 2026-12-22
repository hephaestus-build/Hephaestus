package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.RepositoryIdentityLookup.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepositoryVerifier;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.Created;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.MonitoredRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.NewWorkspace;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Creates a workspace together with the connection that a personal access token gives it.
 * Workspaces owns the workspace, its membership and its monitored repositories; this service owns the token, the
 * provider checks and the connection.
 *
 * <p>Provider checks run before the creation transaction opens, so no provider request holds it open and a refused
 * token or project creates nothing. The workspace and its connection then commit together or not at all.
 */
@Service
public class PatWorkspaceService {

    private final WorkspaceCreation workspaceCreation;
    private final CurrentAccountUsers currentAccountUsers;
    private final GitLabWorkspaceInstance gitLabWorkspaceInstance;
    private final List<SelectedRepositoryVerifier> repositoryVerifiers;
    private final ConnectionService connectionService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public PatWorkspaceService(
            WorkspaceCreation workspaceCreation,
            CurrentAccountUsers currentAccountUsers,
            GitLabWorkspaceInstance gitLabWorkspaceInstance,
            List<SelectedRepositoryVerifier> repositoryVerifiers,
            ConnectionService connectionService,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.workspaceCreation = workspaceCreation;
        this.currentAccountUsers = currentAccountUsers;
        this.gitLabWorkspaceInstance = gitLabWorkspaceInstance;
        this.repositoryVerifiers = repositoryVerifiers;
        this.connectionService = connectionService;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Creates a workspace for the authenticated account with its PAT connection, then announces it once both
     * committed. The PAT travels through {@code ConnectionService.provisionPatConnection}, which encrypts it at rest.
     */
    public Created createWorkspace(CreateWorkspaceRequestDTO request) {
        @Nullable List<RepositoryIdentity> selected = verifiedSelection(request);
        Long groupId = verifiedGroupId(request);
        Created created = Objects.requireNonNull(transactionTemplate.execute(status -> {
            long owner = authenticatedOwner(request);
            return createInTransaction(request, selected, groupId, owner);
        }));
        eventPublisher.publishEvent(
                new WorkspaceCreatedEvent(created.id(), Objects.requireNonNull(request.kind(), "kind is required")));
        return created;
    }

    /**
     * The authenticated account, once it holds a verified link on the workspace's provider, never one of its other
     * links. Creation has no workspace identity yet, and the link is the proof: sign-in records it, while only a sync
     * mirrors the actor, so a first workspace has a link and no actor.
     */
    private long authenticatedOwner(CreateWorkspaceRequestDTO request) {
        if (Objects.requireNonNull(request.kind(), "kind is required") == IntegrationKind.GITLAB) {
            var origin = ScmOrigin.of(gitLabWorkspaceInstance.require(request.serverUrl()));
            long links = currentAccountUsers.providerLinks(IdentityProviderType.GITLAB.name()).stream()
                    .filter(serverUrl -> ScmOrigin.serverUrl(serverUrl).equals(origin))
                    .count();
            if (links != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Connect exactly one GitLab account on this instance before creating a workspace.");
        } else if (currentAccountUsers
                .providerLinks(IdentityProviderType.GITHUB.name())
                .isEmpty()) {
            throw new AccessForbiddenException("Connect your GitHub account before you create a GitHub workspace.");
        }
        return SecurityUtils.getCurrentAccountId().orElseThrow();
    }

    private @Nullable Long verifiedGroupId(CreateWorkspaceRequestDTO request) {
        if (request.kind() != IntegrationKind.GITLAB) return null;
        return repositoryVerifiers.stream()
                .filter(candidate -> candidate.kind() == IntegrationKind.GITLAB)
                .findFirst()
                .orElseThrow(
                        () -> new IllegalStateException("GitLab group verification is not available on this server"))
                .resolveAccountId(
                        Objects.requireNonNull(request.personalAccessToken()),
                        request.serverUrl(),
                        Objects.requireNonNull(request.accountLogin()));
    }

    /**
     * The projects a GitLab request selected, as GitLab reports them to the request's token, or {@code null} when the
     * workspace follows every project of its group.
     */
    private @Nullable List<RepositoryIdentity> verifiedSelection(CreateWorkspaceRequestDTO request) {
        if (!request.hasConsistentRepositorySelection()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Choose all projects without project IDs, or choose SELECTED with at least one project ID."
                            + " Only GitLab workspaces choose projects.");
        }
        List<Long> projectIds = request.selectedProjectIds();
        if (request.repositorySelection() != RepositorySelection.SELECTED || projectIds == null) {
            return null;
        }
        SelectedRepositoryVerifier verifier = repositoryVerifiers.stream()
                .filter(candidate -> candidate.kind() == IntegrationKind.GITLAB)
                .findFirst()
                .orElseThrow(
                        () -> new IllegalStateException("GitLab project selection is not available on this server"));
        return verifier.verify(
                Objects.requireNonNull(request.personalAccessToken(), "personalAccessToken is required"),
                request.serverUrl(),
                Objects.requireNonNull(request.accountLogin(), "accountLogin is required"),
                new LinkedHashSet<>(projectIds));
    }

    private Created createInTransaction(
            CreateWorkspaceRequestDTO request,
            @Nullable List<RepositoryIdentity> selected,
            @Nullable Long groupId,
            long ownerAccount) {
        String workspaceSlug = Objects.requireNonNull(request.workspaceSlug(), "workspaceSlug is required");
        String displayName = Objects.requireNonNull(request.displayName(), "displayName is required");
        String accountLogin = Objects.requireNonNull(request.accountLogin(), "accountLogin is required");
        AccountType accountType = Objects.requireNonNull(request.accountType(), "accountType is required");
        IntegrationKind kind = Objects.requireNonNull(request.kind(), "kind is required");
        String personalAccessToken =
                Objects.requireNonNull(request.personalAccessToken(), "personalAccessToken is required");

        if (kind == IntegrationKind.GITLAB) {
            String serverUrl = gitLabWorkspaceInstance.require(request.serverUrl());
            // GitLab PAT workspaces monitor all repositories in the group by default. Initialization starts once the
            // connection's ACTIVE transition commits, so a selection is in place first.
            Created created = workspaceCreation.create(
                    new NewWorkspace(
                            workspaceSlug,
                            displayName,
                            accountLogin,
                            // resolveAccountId read this namespace as a group, so the request does not decide its type.
                            AccountType.ORG,
                            selected == null ? RepositorySelection.ALL : RepositorySelection.SELECTED,
                            selected == null
                                    ? List.of()
                                    : selected.stream()
                                            .map(project ->
                                                    new MonitoredRepository(project.nativeId(), project.fullPath()))
                                            .toList()),
                    ownerAccount);
            connectionService.provisionPatConnection(
                    created.row(),
                    IntegrationKind.GITLAB,
                    serverUrl,
                    new ConnectionConfig.GitLabConfig(
                            serverUrl, Objects.requireNonNull(groupId), /* gitlabWebhookId */ null, Set.of(), null),
                    personalAccessToken,
                    "create-workspace-" + created.id());
            return created;
        }
        // kind == GITHUB → PAT-backed; App installations bypass this DTO entirely
        // (they arrive via GitHubInstallationProvisioning.createOrUpdateFromInstallation).
        // The DTO validator rejects any other kind.
        String serverUrl = request.serverUrl() != null && !request.serverUrl().isBlank()
                ? request.serverUrl().trim()
                : null;
        Created created = workspaceCreation.create(
                new NewWorkspace(workspaceSlug, displayName, accountLogin, accountType, null, List.of()), ownerAccount);
        connectionService.provisionPatConnection(
                created.row(),
                IntegrationKind.GITHUB,
                "pat",
                new ConnectionConfig.GitHubPatConfig(accountLogin, serverUrl, Set.of()),
                personalAccessToken,
                "create-workspace-" + created.id());
        return created;
    }
}
