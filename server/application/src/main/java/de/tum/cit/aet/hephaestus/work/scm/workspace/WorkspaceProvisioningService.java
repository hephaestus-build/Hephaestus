package de.tum.cit.aet.hephaestus.work.scm.workspace;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.GITHUB_API_BASE_URL;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccountRefusedException;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.provider.RepositoryIdentityLookup.RepositoryIdentity;
import de.tum.cit.aet.hephaestus.connections.provider.SelectedRepositoryVerifier;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmServerEndpointPolicy;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubAuthenticatedUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmApiVersion;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabTokenUserResponse;
import de.tum.cit.aet.hephaestus.work.spi.BootstrapRepositoryLookup;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSlugService;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioning;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Service
@ConditionalOnServerRole
public class WorkspaceProvisioningService implements WorkspaceProvisioning {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceProvisioningService.class);

    private final WorkspaceProperties workspaceProperties;
    private final WorkspaceRoots workspaces;
    private final WorkspaceLookup workspaceLookup;
    private final RepositoryMonitorCommands monitorCommands;
    private final WorkspaceService workspaceService;
    private final WorkspaceSlugService workspaceSlugs;
    private final UserRepository userRepository;
    private final ErasedScmPeople erased;
    private final IdentityProviderLookup identityProviders;
    private final IdentityProviderLookup.Registration sourceNamespaces;
    private final PersonDataCopyFence copies;
    private final WorkspaceMemberships memberships;
    private final MembershipService workspaceMembershipService;
    private final ConnectionService connectionService;
    private final WebClient webClient;
    private final List<SelectedRepositoryVerifier> repositoryVerifiers;
    private final List<BootstrapRepositoryLookup> identityLookups;
    private final ScmServerEndpointPolicy endpoints;
    private final TransactionTemplate writes;
    private final List<WorkspaceRepositoryExclusion> exclusions;

    private final Map<IntegrationKind, WorkspaceProviderAvailability> providerAvailability;

    public WorkspaceProvisioningService(
            WorkspaceProperties workspaceProperties,
            WorkspaceRoots workspaces,
            WorkspaceLookup workspaceLookup,
            RepositoryMonitorCommands monitorCommands,
            WorkspaceService workspaceService,
            WorkspaceSlugService workspaceSlugs,
            UserRepository userRepository,
            ErasedScmPeople erased,
            IdentityProviderLookup identityProviders,
            IdentityProviderLookup.Registration sourceNamespaces,
            PersonDataCopyFence copies,
            WorkspaceMemberships memberships,
            MembershipService workspaceMembershipService,
            ConnectionService connectionService,
            List<WorkspaceProviderAvailability> providerAvailabilityList,
            ScmServerEndpointPolicy endpoints,
            WebClient.Builder webClients,
            List<SelectedRepositoryVerifier> repositoryVerifiers,
            List<BootstrapRepositoryLookup> identityLookups,
            PlatformTransactionManager transactions,
            List<WorkspaceRepositoryExclusion> exclusions) {
        this.writes = new TransactionTemplate(transactions);
        this.exclusions = List.copyOf(exclusions);
        this.repositoryVerifiers = repositoryVerifiers;
        this.identityLookups = identityLookups;
        this.endpoints = endpoints;
        this.workspaceProperties = workspaceProperties;
        this.workspaces = workspaces;
        this.workspaceLookup = workspaceLookup;
        this.monitorCommands = monitorCommands;
        this.workspaceService = workspaceService;
        this.workspaceSlugs = workspaceSlugs;
        this.userRepository = userRepository;
        this.erased = erased;
        this.identityProviders = identityProviders;
        this.sourceNamespaces = sourceNamespaces;
        this.copies = copies;
        this.memberships = memberships;
        this.workspaceMembershipService = workspaceMembershipService;
        this.connectionService = connectionService;
        Map<IntegrationKind, WorkspaceProviderAvailability> map = new EnumMap<>(IntegrationKind.class);
        for (WorkspaceProviderAvailability a : providerAvailabilityList) {
            map.put(a.kind(), a);
        }
        this.providerAvailability = map;
        this.webClient = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl(GITHUB_API_BASE_URL)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(ScmApiVersion::applyToGitHub)
                .build();
    }

    @Override
    public void bootstrapDefaultPatWorkspace() {
        requireNoTransaction();
        if (!workspaceProperties.initDefault()) {
            log.debug("Skipped default PAT workspace bootstrap: reason=bootstrapDisabled");
            return;
        }

        if (workspaceLookup.anyExists()) {
            log.debug("Skipped PAT workspace creation: reason=workspacesAlreadyExist");
            writes.executeWithoutResult(status -> ensureDefaultAdminMembershipIfPresent());
            return;
        }

        WorkspaceProperties.DefaultProperties config = workspaceProperties.defaultProperties();

        String configuredLogin = config.login();
        if (configuredLogin == null || configuredLogin.isBlank()) {
            throw new IllegalStateException("Failed to derive account login for default workspace bootstrap. Set"
                    + " hephaestus.workspace.default.login.");
        }
        String accountLogin = configuredLogin.trim();

        if (isBlank(config.token())) {
            throw new IllegalStateException("Missing PAT for default workspace bootstrap. Configure"
                    + " hephaestus.workspace.default.token or set GITHUB_PAT.");
        }
        String token = Objects.requireNonNull(config.token());

        Supplier<Long> owner = prepareGitHubUserForPAT(token, accountLogin);
        List<RepositoryIdentity> repositories = config.repositoriesToMonitor().stream()
                .map(repo -> repo == null ? null : repo.trim())
                .filter(name -> !isBlank(name))
                .filter(name -> exclusions.stream().noneMatch(exclusion -> exclusion.excludes(name)))
                .map(
                        name -> identityLookups.stream()
                                .filter(lookup -> lookup.kind() == IntegrationKind.GITHUB)
                                .findFirst()
                                .flatMap(lookup -> lookup.resolve(token, name))
                                .filter(identity ->
                                        identity.nativeId() > 0 && name.equalsIgnoreCase(identity.fullPath()))
                                .orElseThrow(
                                        () -> new IllegalStateException(
                                                "We could not verify the GitHub repository ID. Check the repository name and token access.")))
                .toList();
        writes.executeWithoutResult(status -> {
            holdCopiesBeforeOwner();
            if (workspaceLookup.anyExists()) {
                ensureDefaultAdminMembershipIfPresent();
                return;
            }
            Long ownerUserId = owner.get();

            String slug = workspaceSlugs.allocate(accountLogin, "github-pat-" + accountLogin);
            String displayName = accountLogin;

            Workspace workspace =
                    workspaceService.createWorkspace(slug, displayName, accountLogin, AccountType.ORG, ownerUserId);

            workspaces.selectRepositories(workspace.getId(), RepositorySelection.SELECTED);

            // Every PAT connection uses instance_key "pat"; the bearer credential is stored encrypted
            // via the
            // per-row AAD.
            connectionService.provisionPatConnection(
                    workspace,
                    IntegrationKind.GITHUB,
                    "pat",
                    new ConnectionConfig.GitHubPatConfig(accountLogin, null, Set.of()),
                    token,
                    "bootstrap-pat-workspace-" + workspace.getId());

            log.info("Created default PAT workspace: workspaceId={}", workspace.getId());

            for (var identity : repositories) {
                monitorCommands.add(workspace.getId(), identity.fullPath(), identity.nativeId());
            }

            log.info("Completed PAT workspace provisioning: workspaceId={}", workspace.getId());

            ensureAdminMembership(workspace);
        });
    }

    @Override
    public void bootstrapDefaultGitLabPatWorkspace() {
        requireNoTransaction();
        if (!workspaceProperties.initGitlabDefault()) {
            log.debug("Skipped default GitLab PAT workspace bootstrap: reason=bootstrapDisabled");
            return;
        }

        WorkspaceProperties.GitLabDefaultProperties config = workspaceProperties.gitlabDefault();

        String configuredGroupPath = config.login();
        if (configuredGroupPath == null || configuredGroupPath.isBlank()) {
            throw new IllegalStateException("Failed to derive group path for GitLab workspace bootstrap. Set"
                    + " hephaestus.workspace.gitlab-default.login.");
        }
        String groupPath = configuredGroupPath.trim();

        if (isBlank(config.token())) {
            throw new IllegalStateException("Missing PAT for GitLab workspace bootstrap. Set"
                    + " hephaestus.workspace.gitlab-default.token or GITLAB_PAT.");
        }
        String token = Objects.requireNonNull(config.token());

        // A workspace already exists for this account-login. Two cases:
        //   (a) it has an ACTIVE GitLab Connection → already bootstrapped, no-op.
        //   (b) it has an ACTIVE non-GitLab Connection (e.g. GitHub) → refuse cross-vendor
        //       attach; falling through to createWorkspace would crash on the slug unique
        // constraint.
        List<Workspace> existing = workspaceLookup.findByAccountLogin(groupPath);
        if (!existing.isEmpty()) {
            Optional<Workspace> existingGitLab = existing.stream()
                    .filter(workspace -> connectionService
                            .findActive(workspace.getId(), IntegrationKind.GITLAB)
                            .isPresent())
                    .findFirst();
            if (existingGitLab.isPresent()) {
                log.debug(
                        "Skipped GitLab PAT workspace creation, workspace has ACTIVE GitLab"
                                + " Connection: workspaceId={}, groupPath={}",
                        existingGitLab.get().getId(),
                        groupPath);
                return;
            }
            log.warn(
                    "Skipped GitLab PAT workspace creation, matching workspace has no ACTIVE GitLab"
                            + " Connection: workspaceIds={}, groupPath={}",
                    existing.stream().map(Workspace::getId).toList(),
                    groupPath);
            return;
        }

        String serverUrl = resolveGitLabServerUrl(config.serverUrl());
        long groupId = repositoryVerifiers.stream()
                .filter(verifier -> verifier.kind() == IntegrationKind.GITLAB)
                .findFirst()
                .orElseThrow(
                        () -> new IllegalStateException("GitLab group verification is not available on this server"))
                .resolveAccountId(token, serverUrl, groupPath);
        Supplier<Long> owner = prepareGitLabUserForPAT(token, serverUrl, groupPath);
        writes.executeWithoutResult(status -> {
            holdCopiesBeforeOwner();
            if (!workspaceLookup.findByAccountLogin(groupPath).isEmpty()) return;
            Long ownerUserId = owner.get();

            String slug = workspaceSlugs.allocate(groupPath, "gitlab-pat-" + serverUrl + "-" + groupPath);
            String displayName =
                    groupPath.contains("/") ? groupPath.substring(groupPath.lastIndexOf('/') + 1) : groupPath;

            Workspace workspace =
                    workspaceService.createWorkspace(slug, displayName, groupPath, AccountType.ORG, ownerUserId);

            workspaces.selectRepositories(workspace.getId(), RepositorySelection.ALL);

            // The workspace owns the connection; the instance URL distinguishes its provider origin.
            String instanceKey = serverUrl;
            connectionService.provisionPatConnection(
                    workspace,
                    IntegrationKind.GITLAB,
                    instanceKey,
                    new ConnectionConfig.GitLabConfig(serverUrl, groupId, /* gitlabWebhookId */ null, Set.of(), null),
                    token,
                    "bootstrap-gitlab-pat-workspace-" + workspace.getId());

            log.info("Created default GitLab PAT workspace: workspaceId={}", workspace.getId());

            ensureAdminMembership(workspace);
        });
    }

    /**
     * The owner's identity key and account row come after the copy fence, which the new connection also takes: an
     * erasure of the owner holds the fence while it waits for the key. The order is the one {@code ProviderSyncLocks}
     * states. An erasure that commits first makes the bootstrap refuse the owner.
     */
    private void holdCopiesBeforeOwner() {
        copies.holdForCapture();
    }

    private String resolveGitLabServerUrl(@Nullable String configServerUrl) {
        if (!isBlank(configServerUrl)) {
            String url = Objects.requireNonNull(configServerUrl).trim();
            url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
            endpoints.validate(url);
            return url;
        }
        WorkspaceProviderAvailability gitLabAvailability = providerAvailability.get(IntegrationKind.GITLAB);
        if (gitLabAvailability == null) {
            throw new IllegalStateException(
                    "The GitLab provider availability port is not configured. The default GitLab"
                            + " server URL cannot be resolved.");
        }
        return gitLabAvailability
                .hintUrl()
                .orElseThrow(() -> new IllegalStateException("The GitLab provider availability has no connection hint."
                        + " The default server URL is not available."));
    }

    private Supplier<Long> prepareGitLabUserForPAT(String patToken, String serverUrl, String groupPath) {
        Long providerId =
                identityProviders.findId(IdentityProviderType.GITLAB, serverUrl).orElse(null);

        if (providerId != null) {
            Optional<User> existing = userRepository.findByLoginAndProviderId(groupPath, providerId);
            if (existing.isPresent()) {
                return existingOwner(groupPath, providerId, existing.get().getId());
            }
        }

        WebClient gitlabClient = endpoints.clientFor(serverUrl);

        GitLabTokenUserResponse userInfo = null;
        try {
            userInfo = gitlabClient
                    .get()
                    .uri(serverUrl + "/api/v4/user")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + patToken)
                    .retrieve()
                    .bodyToMono(GitLabTokenUserResponse.class)
                    .block(Duration.ofSeconds(10));
        } catch (Exception e) {
            log.debug(
                    "Skipped GitLab token user lookup: serverUrl={}, status={}",
                    serverUrl,
                    e instanceof WebClientResponseException response
                            ? response.getStatusCode().value()
                            : e.getClass().getSimpleName());
        }

        if (userInfo != null && userInfo.id() != null) {
            var user = userInfo;
            Boolean bot = user.bot();
            return () -> upsertGitLabUser(
                    user.id(),
                    user.username() != null ? user.username() : groupPath,
                    user.name(),
                    user.avatarUrl(),
                    user.webUrl(),
                    serverUrl,
                    // GitLab says whether the token's owner is a bot, as it is for an access
                    // token's user.
                    bot == null ? null : (bot ? User.Type.BOT : User.Type.USER));
        }

        // A group ID is not a person's native ID: stored as the owner's mirror row, it could take the profile of the
        // GitLab user who has that ID, including an erased one (#6185).
        throw new IllegalStateException("The GitLab token for group '" + groupPath + "' at " + serverUrl
                + " has no user identity. Use a token whose user GitLab returns from /api/v4/user.");
    }

    private Long upsertGitLabUser(
            Long nativeId,
            String login,
            String name,
            String avatarUrl,
            String webUrl,
            String serverUrl,
            User.@Nullable Type userType) {
        String safeName = name != null ? name : login;
        // GitLab self-hosted instances return relative avatar paths (e.g.
        // /uploads/-/system/user/avatar/123/avatar.png)
        String safeAvatar = avatarUrl != null ? (avatarUrl.startsWith("/") ? serverUrl + avatarUrl : avatarUrl) : "";
        String safeWebUrl = webUrl != null ? webUrl : "";

        Long providerId = identityProviders
                .findId(IdentityProviderType.GITLAB, serverUrl)
                .orElseGet(() -> {
                    log.info("Creating IdentityProvider for self-hosted GitLab:" + " serverUrl={}", serverUrl);
                    return sourceNamespaces.createIdentityProvider(IdentityProviderType.GITLAB, serverUrl);
                });

        requireNotErased(providerId, nativeId);
        userRepository.acquireLoginLock(login, providerId);
        userRepository.freeLoginConflicts(login, nativeId, providerId);
        userRepository.upsertUser(
                nativeId,
                providerId,
                login,
                safeName,
                safeAvatar,
                safeWebUrl,
                userType != null ? userType.name() : null,
                null,
                null,
                null);
        log.info("Upserted user for GitLab workspace bootstrap: nativeId={}, type={}", nativeId, userType);
        return ownerAfterUpsert(nativeId, providerId);
    }

    private void ensureDefaultAdminMembershipIfPresent() {
        String defaultSlug = workspaceProperties.defaultProperties().login();
        Workspace target = null;
        if (!isBlank(defaultSlug)) {
            target = workspaceLookup
                    .findBySlug(Objects.requireNonNull(defaultSlug).trim())
                    .orElse(null);
        }
        if (target == null) {
            target = workspaceLookup.findAny().orElse(null);
        }
        if (target != null) {
            ensureAdminMembership(target);
        }
    }

    private void ensureAdminMembership(Workspace workspace) {
        userRepository.findByLogin("admin").ifPresent(adminUser -> {
            long adminAccountId;
            try {
                adminAccountId = workspaceMembershipService.accountIdForUser(adminUser.getId());
            } catch (HumanAccountRefusedException refused) {
                // The default admin is optional: an erased, disabled or owner-erased identity is skipped, and the
                // bootstrap of the token's owner goes on (#6185).
                log.debug("Skipped default admin addition: reason={}", refused.refusal());
                return;
            }
            if (memberships.hasMembership(workspace.getId(), adminAccountId)) {
                log.debug("Skipped adding default admin, already member: workspaceId={}", workspace.getId());
                return;
            }
            try {
                workspaceMembershipService.createMembership(workspace, adminAccountId, WorkspaceRole.ADMIN);
                log.info("Added default admin to workspace: workspaceId={}," + " role=ADMIN", workspace.getId());
            } catch (IllegalArgumentException ex) {
                log.debug("Skipped default admin addition: workspaceId={}", workspace.getId(), ex);
            }
        });
    }

    private boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    private Supplier<Long> prepareGitHubUserForPAT(String patToken, String accountLogin) {
        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, "https://github.com")
                .orElseThrow(() -> new IllegalStateException("IdentityProvider for GitHub not found"));

        Optional<User> existing = userRepository.findByLoginAndProviderId(accountLogin, providerId);
        if (existing.isPresent()) {
            return existingOwner(accountLogin, providerId, existing.get().getId());
        }

        GitHubAuthenticatedUserDTO userInfo = webClient
                .get()
                .uri("/users/{login}", accountLogin)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + patToken)
                .retrieve()
                .bodyToMono(GitHubAuthenticatedUserDTO.class)
                .block(WebClientConnectors.READ_TIMEOUT);

        if (userInfo == null || userInfo.id() == null) {
            throw new IllegalStateException("Failed to fetch GitHub user info for login '" + accountLogin + "'");
        }

        long userId = Objects.requireNonNull(userInfo.id());
        String login = userInfo.login() != null ? userInfo.login() : accountLogin;
        String name = userInfo.name() != null ? userInfo.name() : accountLogin;
        String avatar = userInfo.avatarUrl() != null ? userInfo.avatarUrl() : "";
        String htmlUrl = userInfo.htmlUrl() != null ? userInfo.htmlUrl() : "";

        return () -> {
            // Three-step upsert (lock, free conflicts, insert) avoids uk_user_login_lower
            // violations under concurrency.
            requireNotErased(providerId, userId);
            userRepository.acquireLoginLock(login, providerId);
            userRepository.freeLoginConflicts(login, userId, providerId);
            userRepository.upsertUser(
                    userId, providerId, login, name, avatar, htmlUrl, User.Type.USER.name(), null, null, null);
            log.info("Upserted user for PAT workspace bootstrap: nativeId={}", userInfo.id());
            return ownerAfterUpsert(userId, providerId);
        };
    }

    private Supplier<Long> existingOwner(String login, long providerId, long userId) {
        return () -> {
            User owner = userRepository
                    .findByLoginAndProviderId(login, providerId)
                    .filter(user -> Objects.equals(user.getId(), userId))
                    .orElseThrow(() -> new IllegalStateException("The bootstrap owner changed during preparation"));
            requireNotErased(providerId, owner.getNativeId());
            return userId;
        };
    }

    /**
     * A bootstrap whose token belongs to an erased person fails before any write: the workspace would otherwise store
     * the person's profile again and make them its owner (#6185).
     */
    private void requireNotErased(long providerId, long nativeId) {
        if (erased.erased(providerId, nativeId))
            throw new IllegalStateException("The bootstrap token belongs to a person whose data was erased. Configure"
                    + " the token of another account.");
    }

    /**
     * The owner's row, found by the native ID that the upsert wrote. A login can belong to another row by then, and an
     * erased person's row holds a tombstone instead of the login (#6185).
     */
    private Long ownerAfterUpsert(long nativeId, long providerId) {
        return userRepository
                .findByNativeIdAndProviderId(nativeId, providerId)
                .map(User::getId)
                .orElseThrow(() -> new IllegalStateException("The bootstrap owner was not found after its upsert"));
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Workspace bootstrap cannot hold a transaction across provider reads");
    }
}
