package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabSyncReports;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Initializes a GitLab PAT workspace by discovering all repositories in its group.
 *
 * <p>The first read of a connection discovers projects, links the organization and creates monitors.
 * A server that continues the job after a project page uses the existing monitors.
 *
 * <p>The token and the webhooks are not part of it: Connection looks after both from the start of the connection.
 *
 * @see de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabGroupSyncService
 */
@Service
public class GitLabInitializationService {

    private static final Logger log = LoggerFactory.getLogger(GitLabInitializationService.class);

    // Core repositories
    private final WorkspaceLookup workspaceLookup;

    // The group project sync is gated by @ConditionalOnProperty: null while GitLab is disabled
    private final @Nullable GitLabGroupSyncService groupSyncService;

    // Lazy-loaded: optional GitLab beans gated by @ConditionalOnProperty
    private final ObjectProvider<GitLabScopeSync> scopeSync;

    private final ActiveConnections sources;
    private final ConnectionStatus connectionStatus;
    private final GitLabRepositoryMonitors repositoryMonitors;
    private final GitLabOrganizationLinkService organizationLinkService;

    public GitLabInitializationService(
            WorkspaceLookup workspaceLookup,
            @Nullable GitLabGroupSyncService groupSyncService,
            ObjectProvider<GitLabScopeSync> scopeSync,
            ActiveConnections sources,
            ConnectionStatus connectionStatus,
            GitLabOrganizationLinkService organizationLinkService,
            GitLabRepositoryMonitors repositoryMonitors) {
        this.workspaceLookup = workspaceLookup;
        this.groupSyncService = groupSyncService;
        this.scopeSync = scopeSync;
        this.sources = sources;
        this.connectionStatus = connectionStatus;
        this.organizationLinkService = organizationLinkService;
        this.repositoryMonitors = repositoryMonitors;
    }

    /** Keep the context for both discovery and the first sync. The runner already owns the job. */
    public void syncNewConnection(long workspaceId, SyncExecutionHandle handle) {
        Workspace workspace = workspaceLookup.find(workspaceId).orElse(null);
        if (workspace == null) {
            handle.reportCancelled();
            return;
        }
        WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(workspace, Set.of(), null));
        try {
            var sync = scopeSync.getObject();
            if (!sync.reachedProjects(workspaceId, handle)) initialize(workspace, handle);
            if (!sync.afterDiscovery(workspaceId, handle)) {
                reportIncomplete(
                        handle, SyncResult.abortedError(0), SyncPhase.CONNECTION, "Sync eligibility check", null);
            }
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    /**
     * Runs the core GitLab initialization sequence for a workspace: project discovery,
     * organization linking and monitor creation.
     *
     * <p>The first read calls this before it reads the projects.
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
        var source = ScmReadTarget.active(sources, workspace.getId(), IntegrationKind.GITLAB)
                .orElse(null);
        if (source == null) {
            return SyncResult.completed(0);
        }

        if (!connectionStatus.hasToken(workspace.getId(), source.connectionId())) {
            log.warn("Skipped GitLab initialization: reason=missingToken, workspaceId={}", workspace.getId());
            reportIncomplete(handle, SyncResult.abortedError(0), SyncPhase.CONNECTION, "Connection token check", null);
            return SyncResult.abortedError(0);
        }

        String accountLogin = source.accountPath();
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

            // Phase 1: Discover group projects via GraphQL. A credential that GitLab already refused is a known
            // state that the admin sees as an attention problem, so discovery does not ask GitLab again.
            // Connection looks at a refused credential every 5 minutes, and finds it accepted again.
            boolean credentialRefused = source.has(ConnectionProblemType.CREDENTIAL_REFUSED);
            if (credentialRefused) {
                log.atWarn()
                        .addKeyValue("event.name", "integration.credential.refused")
                        .addKeyValue("integration.kind", "gitlab")
                        .addKeyValue("workspace.id", workspace.getId())
                        .log("Skipped GitLab project discovery, GitLab refuses the credential");
            }
            GitLabSyncResult discovery =
                    credentialRefused ? null : discoverGroupProjects(workspace, accountLogin, source.serverUrl());
            List<Project> syncedRepos = discovery == null ? List.of() : discovery.synced();
            SyncResult discoveryResult = discovery == null
                    ? SyncResult.abortedError(0)
                    : switch (discovery.status()) {
                        case COMPLETED -> SyncResult.completed(syncedRepos.size());
                        case COMPLETED_WITH_ERRORS -> SyncResult.completedWithWarnings(syncedRepos.size());
                        case ABORTED_RATE_LIMIT -> SyncResult.abortedRateLimit(syncedRepos.size());
                        case ABORTED_ERROR -> SyncResult.abortedError(syncedRepos.size());
                    };
            reportIncomplete(handle, discoveryResult, SyncPhase.REPOSITORIES, "Project discovery", accountLogin);

            // Phase 2: Link organization + create monitors
            if (!syncedRepos.isEmpty()) {
                linkWorkspaceToOrganization(workspace);
                repositoryMonitors.monitorAll(workspace, source.connectionId(), syncedRepos);
            }

            log.info(
                    "Completed GitLab workspace initialization: workspaceId={}, repos={}",
                    workspace.getId(),
                    syncedRepos.size());
            return discoveryResult;
        } finally {
            if (contextOwner) {
                WorkspaceContextHolder.clearContext();
            }
        }
    }

    /**
     * Discovers all projects in the workspace's GitLab group via GraphQL.
     *
     * @return the discovery result, or {@code null} when discovery could not run or failed
     */
    private @Nullable GitLabSyncResult discoverGroupProjects(
            Workspace workspace, String accountLogin, String serverUrl) {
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
            GitLabSyncResult result = groupSyncService.syncGroupProjects(workspace.getId(), accountLogin, serverUrl);
            log.info(
                    "GitLab project discovery: workspaceId={}, status={}, synced={}, failed={}, pages={}",
                    workspace.getId(),
                    result.status(),
                    result.synced().size(),
                    result.projectsSkipped(),
                    result.pagesCompleted());
            return result;
        } catch (SyncRunLostException lost) {
            throw lost;
        } catch (Exception e) {
            log.error("Failed GitLab project discovery: workspaceId={}", workspace.getId(), e);
            return null;
        }
    }

    private void linkWorkspaceToOrganization(Workspace workspace) {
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
