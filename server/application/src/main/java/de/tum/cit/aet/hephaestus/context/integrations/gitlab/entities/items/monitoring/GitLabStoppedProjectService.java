package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RemovedRepositoryWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.ActiveGitLabStops.StoppedProjects;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * A GitLab Stop keeps the repository item and the work the workspace indexed under it. This service lists those
 * stopped projects and removes the kept work of one on request. A removal names the receipt of the Stop it answers
 * and is checked under the connection lock that Stop and Add take, so a request prepared before a later Add and Stop
 * refuses instead of acting on the newer Stop. What Hephaestus made from the work goes with it.
 */
@Service
@RequiredArgsConstructor
public class GitLabStoppedProjectService {

    private static final Logger log = LoggerFactory.getLogger(GitLabStoppedProjectService.class);

    private final ConnectionLocks locks;
    private final ActiveGitLabStops stops;
    private final AuditLog audit;
    private final ConnectedProjectRepository connected;
    private final UnusedRepositories unusedRepositories;
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;
    private final ConversationContextLocks context;
    private final ObjectProvider<RemovedRepositoryWork> derived;

    /**
     * A stopped project whose work the workspace keeps.
     *
     * @param itemId  the workspace's repository item that holds the kept work
     * @param receipt names the Stop that a removal of the kept work answers
     */
    public record KeptProject(long nativeId, long projectId, long itemId, String path, UUID receipt) {}

    @Transactional(readOnly = true)
    public List<KeptProject> getStoppedProjects(long workspaceId, long connectionId) {
        return stops.find(workspaceId, connectionId)
                .map(stopped -> stoppedProjects(workspaceId, stopped))
                .orElse(List.of());
    }

    @Transactional
    public void removeStoppedProject(long workspaceId, long connectionId, long nativeId, UUID stopReceipt) {
        // Taking the lock first: Stop rotates and Add clears the receipt while they hold it.
        var current = locks.holdActive(workspaceId, IntegrationKind.GITLAB, connectionId)
                .flatMap(held -> stops.find(workspaceId, connectionId));
        if (journal.confirmIfRecorded(
                stopReceipt,
                PrivacyJournalKind.REPOSITORY_REMOVED,
                Map.of("workspaceId", workspaceId, "nativeId", nativeId, "connectionId", connectionId))) {
            return;
        }
        StoppedProjects stopped = current.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT, "This GitLab connection is unavailable. Choose an active GitLab connection."));
        KeptProject project = stoppedProjects(workspaceId, stopped).stream()
                .filter(candidate -> candidate.nativeId() == nativeId)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "This workspace keeps no work from a stopped project with this ID."));
        if (!project.receipt().equals(stopReceipt)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This project was added or stopped again after the list was loaded. Reload and try again.");
        }
        unusedRepositories.lockForRemoval(List.of(project.projectId()));
        context.exclude(List.of(workspaceId));
        // The project stays stopped, and the receipt is spent.
        if (!stops.stop(workspaceId, connectionId, project.nativeId(), null)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The project connection changed. Reload and try again.");
        }
        // The native ID and the connection let a recovery stop the project again when its backup lacks the repository
        // row or when the connection ended later.
        Map<String, Object> refs = new HashMap<>(Map.of(
                "workspaceId",
                workspaceId,
                "repositoryId",
                project.projectId(),
                "itemId",
                project.itemId(),
                "nativeId",
                project.nativeId(),
                "connectionId",
                stopped.connectionId()));
        derived.getObject()
                .erase(workspaceId, connectionId, List.of(project.projectId()))
                .ifPresent(through -> refs.put("copiesErasedThrough", through));
        // The workspace no longer monitors the source, so this unindexes its repository item.
        eventPublisher.publishEvent(
                new RepositoryMonitoringChangedEvent(workspaceId, connectionId, List.of(project.projectId())));
        unusedRepositories.deleteIfUnused(project.projectId());
        journal.record(stopReceipt, PrivacyJournalKind.REPOSITORY_REMOVED, refs);
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.STOPPED_PROJECT_WORK,
                project.nativeId(),
                workspaceId,
                new StoppedProjectWorkAuditSnapshot(project.nativeId())));
        log.info(
                "Removed kept work of stopped GitLab project: repositoryId={}, workspaceId={}",
                project.projectId(),
                workspaceId);
    }

    /** Kept roots of this connection's GitLab origin whose project the connection excludes under a receipt. */
    private List<KeptProject> stoppedProjects(long workspaceId, StoppedProjects stopped) {
        return connected.findKept(workspaceId, stopped.connectionId()).stream()
                .filter(row -> ServerAddress.same(stopped.serverUrl(), row.getServerUrl()))
                .flatMap(row -> stopped.receipt(row.getNativeId()).stream()
                        .map(receipt -> new KeptProject(
                                row.getNativeId(), row.getProjectId(), row.getItemId(), row.getPath(), receipt)))
                .toList();
    }
}
