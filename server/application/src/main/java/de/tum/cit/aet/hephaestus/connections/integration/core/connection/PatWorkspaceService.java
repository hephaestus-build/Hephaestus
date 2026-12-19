package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.identity.GitLabWorkspaceInstance;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.RepositoryIdentityLookup.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.SelectedRepositoryVerifier;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.core.exception.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceQueryService;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.Created;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.MonitoredRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCreation.NewWorkspace;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Workspaces that a personal access token connects: creating one with its token, and replacing the token later.
 * Workspaces owns the workspace, its membership and its monitored repositories; this service owns the token, the
 * provider checks and the connection.
 *
 * <p>Provider checks run before the creation transaction opens, so no provider request holds it open and a refused
 * token or project creates nothing. The workspace and its connection then commit together or not at all.
 */
@Service
public class PatWorkspaceService {

    private static final Logger log = LoggerFactory.getLogger(PatWorkspaceService.class);

    private final WorkspaceCreation workspaceCreation;
    private final WorkspaceQueryService workspaceQueries;
    private final MembershipService membershipService;
    private final CurrentAccountUsers currentAccountUsers;
    private final GitLabWorkspaceInstance gitLabWorkspaceInstance;
    private final List<SelectedRepositoryVerifier> repositoryVerifiers;
    private final ConnectionService connectionService;
    private final ConfigAuditPort configAudit;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public PatWorkspaceService(
            WorkspaceCreation workspaceCreation,
            WorkspaceQueryService workspaceQueries,
            MembershipService membershipService,
            CurrentAccountUsers currentAccountUsers,
            GitLabWorkspaceInstance gitLabWorkspaceInstance,
            List<SelectedRepositoryVerifier> repositoryVerifiers,
            ConnectionService connectionService,
            ConfigAuditPort configAudit,
            Clock clock,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.workspaceCreation = workspaceCreation;
        this.workspaceQueries = workspaceQueries;
        this.membershipService = membershipService;
        this.currentAccountUsers = currentAccountUsers;
        this.gitLabWorkspaceInstance = gitLabWorkspaceInstance;
        this.repositoryVerifiers = repositoryVerifiers;
        this.connectionService = connectionService;
        this.configAudit = configAudit;
        this.clock = clock;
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
            return createInTransaction(request, selected, groupId, () -> owner);
        }));
        eventPublisher.publishEvent(
                new WorkspaceCreatedEvent(created.id(), Objects.requireNonNull(request.kind(), "kind is required")));
        return created;
    }

    /**
     * Creates a workspace with its PAT connection for a given owner, without the linked-owner check, and announces
     * nothing. No production code calls it: integration tests use it to create a PAT workspace. The HTTP path uses
     * {@link #createWorkspace(CreateWorkspaceRequestDTO)}, which takes the owner from the authenticated account.
     */
    public Created createWorkspace(CreateWorkspaceRequestDTO request, long ownerUserId) {
        @Nullable List<RepositoryIdentity> selected = verifiedSelection(request);
        Long groupId = verifiedGroupId(request);
        return Objects.requireNonNull(transactionTemplate.execute(status -> createInTransaction(
                request, selected, groupId, () -> membershipService.accountIdForUser(ownerUserId))));
    }

    /**
     * Replaces the token of the workspace's active GitHub or GitLab connection. The kind comes from that connection.
     * The write says whether a token was there to replace; it never reads the old one, since this is the way out for a
     * token the server can no longer read, and it refuses a connection whose mode takes no token. The workspace it
     * returns is read in the same transaction, so it is the one whose token was replaced.
     */
    public WorkspaceDTO replaceToken(long workspaceId, String workspaceSlug, String token) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            // The caller holds both; a slug that a purged workspace released may name another workspace by now.
            if (!workspaceQueries.holdsSlug(workspaceId, workspaceSlug)) {
                throw new EntityNotFoundException("Workspace", Long.toString(workspaceId));
            }
            IntegrationKind kind = connectionService
                    .findActiveProviderKind(workspaceId)
                    .filter(k -> k == IntegrationKind.GITHUB || k == IntegrationKind.GITLAB)
                    .orElseThrow(
                            () -> new IllegalStateException(
                                    "This workspace has no connection to GitHub or GitLab. Connect one before you replace its token."));
            BearerTokenReplacement rotation = connectionService
                    .rotateBearerToken(workspaceId, kind, new BearerToken(token, null), null)
                    .orElseThrow(
                            () -> new IllegalStateException(
                                    "This workspace has no active connection to update. Connect GitHub or GitLab, then try again."));
            // rotatedAt is what makes this row exist at all: rotating an already-set token leaves every other
            // component identical, and ConfigAuditRecorder drops an UPDATE whose diff is empty, so a presence-only
            // snapshot would silently record nothing for the most sensitive change here.
            configAudit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.WORKSPACE_TOKEN,
                    workspaceId,
                    workspaceId,
                    new TokenSnapshot(rotation.replacedExisting(), kind.name(), null),
                    new TokenSnapshot(true, kind.name(), clock.instant())));
            log.info("Updated workspace PAT: workspaceId={}, kind={}", workspaceId, kind);
            return workspaceQueries
                    .findWorkspaceDTO(workspaceId, workspaceSlug)
                    .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        }));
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
                    .filter(serverUrl -> ScmOrigin.of(serverUrl).equals(origin))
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
            LongSupplier ownerAccount) {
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
                            accountType,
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

    /** Presence of a stored SCM token, never the token itself. */
    public record TokenSnapshot(
            boolean tokenSet,
            @Nullable String providerKind,
            @Nullable Instant rotatedAt) implements ConfigAuditSnapshot {}
}
