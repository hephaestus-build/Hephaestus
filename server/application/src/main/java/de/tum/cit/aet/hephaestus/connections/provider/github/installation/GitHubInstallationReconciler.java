package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.InstallationData;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProvisioningHook;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * Reconciles GitHub App installations against the workspace registry.
 *
 * <p>At startup (and on-demand), enumerates every installation the configured App can see
 * and ensures each one maps to an active workspace — creating, suspending, or repointing
 * workspaces as the App's installation list changes. Lives in the GitHub adapter so the
 * workspace module never imports {@link GitHubAppTokenService} or speaks the
 * {@code /app/installations} payload shape. It does not enumerate an installation's repositories:
 * the sync of the connection reads them later, so a slow installation does not delay the other
 * workspaces.
 *
 * <p>Intentionally not {@code @Transactional}: per-installation reconciliation runs in
 * isolated paths so one failed installation doesn't roll back the rest. Errors are logged
 * and swallowed; the worst case is a stale workspace, which the next startup retry fixes.
 */
@Service
@ConditionalOnServerRole
public class GitHubInstallationReconciler implements WorkspaceProvisioningHook {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void reconcile() {
        ensureGitHubAppInstallations();
    }

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationReconciler.class);
    private static final int INSTALLATIONS_PAGE_SIZE = 100;

    private final GitHubAppTokenService gitHubAppTokenService;
    private final GitHubInstallationBinding binding;
    private final InstallationListener installationListener;
    private final WorkspaceService workspaceService;
    private final WebClient webClient;

    public GitHubInstallationReconciler(
            GitHubAppTokenService gitHubAppTokenService,
            GitHubInstallationBinding binding,
            InstallationListener installationListener,
            WorkspaceService workspaceService,
            WebClient.Builder webClients) {
        this.gitHubAppTokenService = gitHubAppTokenService;
        this.binding = binding;
        this.installationListener = installationListener;
        this.workspaceService = workspaceService;
        this.webClient = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl(GitHubRestApi.BASE_URL)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(GitHubRestApi::setVersion)
                .build();
    }

    /**
     * Enumerates GitHub App installations and ensures each has a corresponding workspace.
     *
     * <p>No-op if the App is unconfigured. Per-installation failures are logged but do not
     * abort the loop.
     */
    public void ensureGitHubAppInstallations() {
        if (!gitHubAppTokenService.isAppConfigured()) {
            log.info(
                    "Skipped GitHub App installation processing: reason=credentialsNotConfigured, appId={}",
                    gitHubAppTokenService.appId());
            return;
        }

        try {
            String appJwt = gitHubAppTokenService.generateAppJWT();

            AppInfoResponse appInfo = webClient
                    .get()
                    .uri("/app")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                    .retrieve()
                    .bodyToMono(AppInfoResponse.class)
                    .block(WebClientConnectors.READ_TIMEOUT);

            if (appInfo == null) {
                log.warn("Skipped GitHub App processing: reason=nullAppInfoResponse");
                return;
            }

            log.info(
                    "Authenticated as GitHub App: appName={}, appSlug={}, appId={}",
                    appInfo.name(),
                    appInfo.slug(),
                    appInfo.id());

            List<InstallationDto> installations = listInstallations(appJwt);

            if (installations.isEmpty()) {
                log.warn(
                        "Skipped GitHub App processing: reason=noInstallations, appSlug={}, appId={}",
                        appInfo.slug(),
                        appInfo.id());
                return;
            }

            log.info(
                    "Ensured GitHub App installations reflected as workspaces: installationCount={}",
                    installations.size());

            for (InstallationDto installation : installations) {
                log.info(
                        "Processed GitHub App installation: installationId={}, selection={}",
                        installation.id(),
                        installation.repositorySelection());
                recordApp(installation.id());
                try {
                    synchronizeInstallation(installation);
                } catch (RuntimeException e) {
                    log.warn("Failed to reconcile GitHub App installation: installationId={}", installation.id(), e);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to reconcile GitHub App installations: reason=apiError", e);
        }
    }

    /** Reads every page before the caller changes a workspace, so a page that fails changes nothing. */
    private List<InstallationDto> listInstallations(String appJwt) {
        var installations = new ArrayList<InstallationDto>();
        for (int page = 1; ; page++) {
            List<InstallationDto> found = Objects.requireNonNull(webClient
                    .get()
                    .uri("/app/installations?per_page={size}&page={page}", INSTALLATIONS_PAGE_SIZE, page)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + appJwt)
                    .retrieve()
                    .bodyToFlux(InstallationDto.class)
                    .collectList()
                    .block(WebClientConnectors.READ_TIMEOUT));
            installations.addAll(found);
            if (found.size() < INSTALLATIONS_PAGE_SIZE) return installations;
        }
    }

    /** A failure here must not keep the installation from its sync, which also pauses a suspended one. */
    private void recordApp(long installationId) {
        try {
            binding.recordApp(installationId);
        } catch (RuntimeException e) {
            log.warn("Failed to record the App of a GitHub installation: installationId={}", installationId, e);
        }
    }

    private void synchronizeInstallation(InstallationDto installation) {
        if (installation.account() == null) {
            log.warn("Skipped installation sync: reason=noAccountInfo, installationId={}", installation.id());
            return;
        }

        if (installation.suspendedAt() != null) {
            log.info("Skipped installation sync: reason=suspended, installationId={}", installation.id());
            gitHubAppTokenService.markInstallationSuspended(installation.id());
            // A workspace already paused by an admin must also remember the provider pause.
            installationListener.onInstallationSuspended(installation.id());
            return;
        }
        gitHubAppTokenService.markInstallationActive(installation.id());

        long installationId = installation.id();
        var account = installation.account();
        AccountType accountType =
                "Organization".equalsIgnoreCase(account.type()) ? AccountType.ORGANIZATION : AccountType.USER;
        RepositorySelection selection = convertRepositorySelection(installation.repositorySelection());
        log.info("Ensured installation workspace: installationId={}, selection={}", installationId, selection);

        // The sync of the connection reads the repositories of the installation, so the report names none.
        var reported = binding.report(
                new InstallationData(
                        installationId, account.id(), account.login(), accountType, account.avatarUrl(), List.of()),
                selection);
        if (reported.filtered()) {
            log.info("Skipped installation sync: reason=filteredByScope, installationId={}", installationId);
            return;
        }

        // Also without a workspace to bind: GitHub can have paused one before an admin ended its connection. The mark
        // shows a suspend event that arrived during the bind.
        if (!gitHubAppTokenService.isInstallationMarkedSuspended(installationId)) {
            installationListener.onInstallationResumed(installationId);
        }
        Long workspaceId = reported.workspaceId();
        if (workspaceId == null) {
            log.info("Skipped installation sync: reason=noWorkspace, installationId={}", installationId);
            return;
        }

        // The bind leaves a workspace that reads GitHub with a stored token as it is, so only this renames it.
        workspaceService.updateAccountLogin(workspaceId, account.login());

        log.info("Configured organization sync via webhooks: workspaceId={}", workspaceId);
    }

    private @Nullable RepositorySelection convertRepositorySelection(@Nullable String selection) {
        if (selection == null) {
            return null;
        }
        return switch (selection.toLowerCase(Locale.ROOT)) {
            case "all" -> RepositorySelection.ALL;
            case "selected" -> RepositorySelection.SELECTED;
            default -> null;
        };
    }

    // DTOs for GitHub REST API

    private record AppInfoResponse(long id, String name, String slug, OwnerDto owner) {}

    private record OwnerDto(String login) {}

    private record InstallationDto(
            long id,
            AccountDto account,
            @JsonProperty("repository_selection") String repositorySelection,
            @JsonProperty("suspended_at") Instant suspendedAt) {}

    private record AccountDto(
            Long id,
            String login,
            String type,
            @JsonProperty("avatar_url") String avatarUrl) {}
}
