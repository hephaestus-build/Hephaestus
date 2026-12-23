package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabSyncSetup;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabSyncReports;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;

/**
 * Initializes a GitLab PAT workspace by discovering all repositories in its group.
 *
 * <p>Encapsulates the GitLab-specific initialization sequence that runs both at
 * workspace creation time (async, fire-and-forget) and during startup activation.
 * The sequence:
 * <ol>
 *   <li>Token rotation (if expiring soon)</li>
 *   <li>Group project sync via GraphQL (discovers all projects in group + subgroups)</li>
 *   <li>Organization linking (workspace → synced Organization entity)</li>
 *   <li>Repository monitor creation (RepositoryToMonitor entries for each project)</li>
 * </ol>
 *
 * <p>The webhooks are not part of it: Connections registers them when the connection starts.
 *
 * <p>This service is intentionally in the {@code workspace} package because it bridges
 * workspace lifecycle (creation/activation) with work.scm sync services. The dependency
 * direction is always {@code workspace → work.scm}, never the reverse.
 *
 * @see WorkspaceActivationService
 * @see de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService
 */
@Service
public class GitLabInitializationService {

    private static final Logger log = LoggerFactory.getLogger(GitLabInitializationService.class);

    // Core repositories
    private final WorkspaceLookup workspaceLookup;

    // The group project sync is gated by @ConditionalOnProperty: null while GitLab is disabled
    private final @Nullable GitLabGroupSyncService groupSyncService;

    // Lazy-loaded: optional GitLab beans gated by @ConditionalOnProperty
    private final ObjectProvider<GitLabSyncSetup> setupProvider;
    private final ObjectProvider<GitLabDataSyncTrigger> dataSyncTriggerProvider;

    private final SourceConnections sources;
    private final SourceCredentials credentials;
    private final GitLabRepositoryMonitors repositoryMonitors;
    private final GitLabOrganizationLinkService organizationLinkService;

    // Infrastructure
    private final AsyncTaskExecutor monitoringExecutor;

    public GitLabInitializationService(
            WorkspaceLookup workspaceLookup,
            @Nullable GitLabGroupSyncService groupSyncService,
            ObjectProvider<GitLabSyncSetup> setupProvider,
            ObjectProvider<GitLabDataSyncTrigger> dataSyncTriggerProvider,
            SourceConnections sources,
            SourceCredentials credentials,
            GitLabOrganizationLinkService organizationLinkService,
            GitLabRepositoryMonitors repositoryMonitors,
            @Qualifier("monitoringExecutor") AsyncTaskExecutor monitoringExecutor) {
        this.workspaceLookup = workspaceLookup;
        this.groupSyncService = groupSyncService;
        this.setupProvider = setupProvider;
        this.dataSyncTriggerProvider = dataSyncTriggerProvider;
        this.sources = sources;
        this.credentials = credentials;
        this.organizationLinkService = organizationLinkService;
        this.repositoryMonitors = repositoryMonitors;
        this.monitoringExecutor = monitoringExecutor;
    }

    /**
     * Triggers GitLab workspace initialization asynchronously. Returns immediately so the
     * caller's HTTP response is not blocked; discovery and full sync run on
     * the monitoring executor, in that order.
     */
    public void initializeAsync(Long workspaceId) {
        monitoringExecutor.execute(() -> {
            try {
                Workspace workspace = workspaceLookup.find(workspaceId).orElse(null);
                if (workspace == null) {
                    log.warn(
                            "Skipped async GitLab initialization: reason=workspaceNotFound, workspaceId={}",
                            workspaceId);
                    return;
                }

                // Set workspace context for entire lifecycle (init + sync).
                // initialize() checks contextOwner and won't double-set/clear.
                // GitLab workspaces never have a GitHub App installation id.
                WorkspaceContext context =
                        WorkspaceContext.fromWorkspace(workspace, Set.of(), /* installationId */ null);
                WorkspaceContextHolder.setContext(context);
                try {
                    dataSyncTriggerProvider.getObject().syncAllRepositories(workspaceId);
                } finally {
                    WorkspaceContextHolder.clearContext();
                }
            } catch (Exception e) {
                log.error("Failed async GitLab workspace initialization: workspaceId={}", workspaceId, e);
            }
        });
    }

    /**
     * Runs the core GitLab initialization sequence for a workspace: project discovery,
     * organization linking and monitor creation.
     *
     * <p>The lifecycle data sync trigger calls this before the full data sync, including activation
     * submitted through {@link #initializeAsync(Long)}.
     *
     * <p>Each phase is isolated: a failed or partial discovery still monitors the repositories it found. The next
     * full sync discovers the others and links an organization that is not linked yet.
     *
     * @param workspace the GITLAB_PAT workspace to initialize
     * @return discovery outcome, with the number of projects discovered
     */
    public SyncResult initialize(Workspace workspace) {
        return initialize(workspace, null);
    }

    public SyncResult initialize(Workspace workspace, @Nullable SyncExecutionHandle handle) {
        if (sources.findActive(workspace.getId(), IntegrationKind.GITLAB).isEmpty()) {
            return SyncResult.completed(0);
        }

        boolean hasToken = credentials
                .findActiveBearerToken(workspace.getId(), IntegrationKind.GITLAB)
                .map(b -> b.token() != null && !b.token().isBlank())
                .orElse(false);
        if (!hasToken) {
            log.warn("Skipped GitLab initialization: reason=missingToken, workspaceId={}", workspace.getId());
            reportIncomplete(handle, SyncResult.abortedError(0), SyncPhase.CONNECTION, "Connection token check", null);
            return SyncResult.abortedError(0);
        }

        String accountLogin = workspace.getAccountLogin();
        if (accountLogin == null || accountLogin.isBlank()) {
            log.warn("Skipped GitLab initialization: reason=missingAccountLogin, workspaceId={}", workspace.getId());
            reportIncomplete(handle, SyncResult.abortedError(0), SyncPhase.CONNECTION, "Connected group check", null);
            return SyncResult.abortedError(0);
        }

        // Only set context if not already set (avoids clearing caller's context).
        // GitLab workspaces never have a GitHub App installation id.
        boolean contextOwner = WorkspaceContextHolder.getContext() == null;
        if (contextOwner) {
            WorkspaceContext context = WorkspaceContext.fromWorkspace(workspace, Set.of(), /* installationId */ null);
            WorkspaceContextHolder.setContext(context);
        }
        try {
            log.info("Starting GitLab workspace initialization: workspaceId={}", workspace.getId());

            // Phase 0: Token rotation
            SyncResult result = rotateToken(workspace.getId(), handle);

            // Phase 1: Discover group projects via GraphQL. A credential that GitLab already refused is a known
            // state that the admin sees as an attention problem, so discovery does not ask GitLab again. The
            // token inspection above still runs: it is the call that sees the credential accepted again.
            boolean credentialRefused = sources.findActive(workspace.getId(), IntegrationKind.GITLAB)
                    .filter(source -> source.health().credentialRefused())
                    .isPresent();
            if (credentialRefused) {
                log.atWarn()
                        .addKeyValue("event.name", "integration.credential.refused")
                        .addKeyValue("integration.kind", "gitlab")
                        .addKeyValue("workspace.id", workspace.getId())
                        .log("Skipped GitLab project discovery, the credential is refused until a reconnect");
            }
            GitLabSyncResult discovery = credentialRefused ? null : discoverGroupProjects(workspace);
            List<Repository> syncedRepos = discovery == null ? List.of() : discovery.synced();
            SyncResult discoveryResult = discovery == null
                    ? SyncResult.abortedError(0)
                    : switch (discovery.status()) {
                        case COMPLETED -> SyncResult.completed(syncedRepos.size());
                        case COMPLETED_WITH_ERRORS -> SyncResult.completedWithWarnings(syncedRepos.size());
                        case ABORTED_RATE_LIMIT -> SyncResult.abortedRateLimit(syncedRepos.size());
                        case ABORTED_ERROR -> SyncResult.abortedError(syncedRepos.size());
                    };
            reportIncomplete(handle, discoveryResult, SyncPhase.REPOSITORIES, "Project discovery", accountLogin);
            result = SyncResult.merge(result, discoveryResult);

            // Phase 2: Link organization + create monitors
            if (!syncedRepos.isEmpty()) {
                linkWorkspaceToOrganization(workspace);
                repositoryMonitors.monitorAll(workspace, syncedRepos);
            }

            log.info(
                    "Completed GitLab workspace initialization: workspaceId={}, repos={}",
                    workspace.getId(),
                    syncedRepos.size());
            return result;
        } finally {
            if (contextOwner) {
                WorkspaceContextHolder.clearContext();
            }
        }
    }

    /** Rotates the token when it expires soon; a failed attempt contributes warnings without stopping discovery. */
    private SyncResult rotateToken(long workspaceId, @Nullable SyncExecutionHandle handle) {
        var setup = setupProvider.getIfAvailable();
        if (setup == null) {
            return SyncResult.completed(0);
        }
        try {
            setup.rotateTokenIfNeeded(workspaceId);
            return SyncResult.completed(0);
        } catch (Exception e) {
            log.warn("Token rotation failed (non-fatal): workspaceId={}", workspaceId, e);
            if (handle != null) {
                handle.reportWarnings(SyncProgress.of(SyncPhase.CONNECTION, "Token rotation did not complete."));
            }
            return SyncResult.completedWithWarnings(0);
        }
    }

    /**
     * Discovers all projects in the workspace's GitLab group via GraphQL.
     *
     * @return the discovery result, or {@code null} when discovery could not run or failed
     */
    private @Nullable GitLabSyncResult discoverGroupProjects(Workspace workspace) {
        if (groupSyncService == null) {
            log.warn(
                    "Skipped GitLab project discovery: reason=syncServiceUnavailable, workspaceId={}",
                    workspace.getId());
            return null;
        }

        try {
            // Pass the connection's server URL so per-instance repos get stamped with the matching
            // git_provider row instead of falling back to the global default (which silently fuses
            // cross-instance identities under gitlab.com).
            String serverUrl = sources.findActive(workspace.getId(), IntegrationKind.GITLAB)
                    .map(SourceConnection::serverUrl)
                    .orElse(null);
            GitLabSyncResult result =
                    groupSyncService.syncGroupProjects(workspace.getId(), workspace.getAccountLogin(), serverUrl);
            log.info(
                    "GitLab project discovery: workspaceId={}, status={}, synced={}, failed={}, pages={}",
                    workspace.getId(),
                    result.status(),
                    result.synced().size(),
                    result.projectsSkipped(),
                    result.pagesCompleted());
            return result;
        } catch (Exception e) {
            log.error("Failed GitLab project discovery: workspaceId={}", workspace.getId(), e);
            return null;
        }
    }

    public void linkWorkspaceToOrganization(Workspace workspace) {
        organizationLinkService.link(workspace);
    }

    private static void reportIncomplete(
            @Nullable SyncExecutionHandle handle,
            SyncResult result,
            SyncPhase phase,
            String operation,
            @Nullable String resource) {
        GitLabSyncReports.warn(handle, result.status(), phase, operation, resource);
    }
}
