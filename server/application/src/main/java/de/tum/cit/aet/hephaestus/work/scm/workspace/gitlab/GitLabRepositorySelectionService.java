package de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import io.micrometer.common.util.StringUtils;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Reads and changes whether a GitLab workspace follows every project of its group or only the ones it monitors. */
@Service
@WorkspaceAgnostic("Manages workspace-repository mapping configuration")
public class GitLabRepositorySelectionService {

    private static final Logger log = LoggerFactory.getLogger(GitLabRepositorySelectionService.class);

    private final WorkspaceLocks workspaceLocks;

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceSyncStates states;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final AuditLog audit;
    private final TransactionTemplate transactionTemplate;

    public GitLabRepositorySelectionService(
            WorkspaceLocks workspaceLocks,
            WorkspaceLookup workspaceLookup,
            WorkspaceSyncStates states,
            ActiveConnections sources,
            ConnectionLocks locks,
            AuditLog audit,
            TransactionTemplate transactionTemplate) {
        this.workspaceLocks = workspaceLocks;
        this.workspaceLookup = workspaceLookup;
        this.states = states;
        this.sources = sources;
        this.locks = locks;
        this.audit = audit;
        this.transactionTemplate = transactionTemplate;
    }

    /** Whether the workspace's GitLab connection follows every project of its group, as stored now. */
    @Transactional(readOnly = true)
    public RepositorySelection getGitLabRepositorySelection(WorkspaceContext workspaceContext, long connectionId) {
        String slug = requireSlug(workspaceContext);
        Long workspaceId = requireWorkspace(slug).id();
        var source = sources.findActive(workspaceId, connectionId)
                .filter(active -> IntegrationKind.GITLAB.equals(active.kind()))
                .orElseThrow(() -> gitLabNotActive(slug));
        return storedSelection(workspaceId, source.connectionId());
    }

    /** Changes the selection under the same lifecycle lock as Add, Stop, and discovery. */
    public RepositorySelection updateGitLabRepositorySelection(
            WorkspaceContext workspaceContext, long connectionId, RepositorySelection requested) {
        String slug = requireSlug(workspaceContext);
        Long workspaceId = requireWorkspace(slug).id();
        RepositorySelection selection = transactionTemplate.execute(status -> {
            var _ = workspaceLocks
                    .lock(workspaceId)
                    .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
            var held = sources.findActive(workspaceId, connectionId)
                    .filter(active -> IntegrationKind.GITLAB.equals(active.kind()))
                    .flatMap(active -> locks.hold(workspaceId, active.fencingToken()))
                    .orElseThrow(() -> gitLabNotActive(slug));
            RepositorySelection stored =
                    storedSelection(workspaceId, held.fencingToken().connectionId());
            if (stored == requested) return stored;
            states.select(workspaceId, held.fencingToken().connectionId(), requested);
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.PROJECT_SELECTION,
                    workspaceId,
                    workspaceId,
                    new ProjectSelectionAuditSnapshot(stored),
                    new ProjectSelectionAuditSnapshot(requested)));
            log.info(
                    "Changed GitLab project selection: workspaceId={}, from={}, to={}", workspaceId, stored, requested);
            return requested;
        });
        return Objects.requireNonNull(selection);
    }

    /** A workspace without a stored choice follows every project, as discovery and admission already treat it. */
    RepositorySelection storedSelection(long workspaceId, long connectionId) {
        return states.followsSelectedOnly(workspaceId, connectionId)
                ? RepositorySelection.SELECTED
                : RepositorySelection.ALL;
    }

    private SyncedWorkspace requireWorkspace(String slug) {
        if (StringUtils.isBlank(slug)) {
            throw new IllegalArgumentException("Workspace slug must not be blank.");
        }
        return workspaceLookup.findBySlug(slug).orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
    }

    private static String requireSlug(WorkspaceContext workspaceContext) {
        Objects.requireNonNull(workspaceContext, "WorkspaceContext must not be null");
        String slug = workspaceContext.slug();
        if (StringUtils.isBlank(slug)) {
            throw new IllegalArgumentException("Workspace context slug must not be blank.");
        }
        return slug;
    }

    private static ResponseStatusException gitLabNotActive(String slug) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                LoggingUtils.sanitizeForLog("The workspace “" + slug + "” has no active GitLab connection."
                        + " Only a connected GitLab workspace chooses which projects it follows."));
    }
}
