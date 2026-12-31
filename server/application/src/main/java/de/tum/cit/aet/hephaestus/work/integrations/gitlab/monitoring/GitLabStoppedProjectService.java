package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.ActiveGitLabStops.StoppedProjects;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * A GitLab Stop keeps the repository item and the work the workspace indexed under it. This service lists those
 * stopped projects and removes the kept work of one on request. A removal names the receipt of the Stop it answers
 * and is checked under the connection lock that Stop and Add take, so a request prepared before a later Add and Stop
 * refuses instead of acting on the newer Stop. Practice reviews, results and feedback about the work keep their own
 * retention.
 */
@Service
@RequiredArgsConstructor
public class GitLabStoppedProjectService {

    private static final Logger log = LoggerFactory.getLogger(GitLabStoppedProjectService.class);

    private final ConnectionLocks locks;
    private final ActiveGitLabStops stops;
    private final AuditLog audit;
    private final ScmItemQueryRepository items;
    private final UnusedRepositories unusedRepositories;
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;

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
        remove(workspaceId, connectionId, "nativeId", nativeId, KeptProject::nativeId, stopReceipt);
    }

    /** As {@link #removeStoppedProject}, for the address that names the item. It goes with that address. */
    @Transactional
    public void removeStoppedProjectOfItem(long workspaceId, long connectionId, long itemId, UUID stopReceipt) {
        remove(workspaceId, connectionId, "itemId", itemId, KeptProject::itemId, stopReceipt);
    }

    private void remove(
            long workspaceId,
            long connectionId,
            String idName,
            long id,
            ToLongFunction<KeptProject> idOf,
            UUID stopReceipt) {
        // Taking the lock first: Stop rotates and Add clears the receipt while they hold it.
        var current = locks.holdActive(workspaceId, IntegrationKind.GITLAB, connectionId)
                .flatMap(held -> stops.find(workspaceId, connectionId));
        if (journal.confirmIfRecorded(
                stopReceipt,
                PrivacyJournalKind.REPOSITORY_REMOVED,
                Map.of("workspaceId", workspaceId, idName, id, "connectionId", connectionId))) {
            return;
        }
        StoppedProjects stopped = current.orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT, "This GitLab connection is unavailable. Choose an active GitLab connection."));
        KeptProject project = stoppedProjects(workspaceId, stopped).stream()
                .filter(candidate -> idOf.applyAsLong(candidate) == id)
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "This workspace keeps no work from a stopped project with this ID."));
        if (!project.receipt().equals(stopReceipt)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This project was added or stopped again after the list was loaded. Reload and try again.");
        }
        unusedRepositories.lockForRemoval(List.of(project.projectId()));
        // The project stays stopped, and the receipt is spent.
        if (!stops.stop(workspaceId, connectionId, project.nativeId(), null)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The project connection changed. Reload and try again.");
        }
        // The workspace no longer monitors the source, so this unindexes its repository item.
        eventPublisher.publishEvent(
                new RepositoryMonitoringChangedEvent(workspaceId, connectionId, List.of(project.projectId())));
        unusedRepositories.deleteIfUnused(project.projectId());
        journal.record(
                stopReceipt,
                PrivacyJournalKind.REPOSITORY_REMOVED,
                // The native ID and the connection let a recovery stop the project again when its backup lacks the
                // repository row or when the connection ended later.
                Map.of(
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
        Optional<String> origin = ScmOrigin.of(stopped.serverUrl());
        if (origin.isEmpty()) return List.of();
        return items
                .unmonitored(
                        workspaceId,
                        stopped.connectionId(),
                        ScmItemEvents.REPOSITORY.value(),
                        IntegrationKind.GITLAB.name())
                .stream()
                .filter(row -> origin.equals(ScmOrigin.of(row.getServerUrl())))
                .flatMap(row -> stopped.receipt(row.getNativeId()).stream()
                        .map(receipt -> new KeptProject(
                                row.getNativeId(),
                                row.getRepositoryId(),
                                row.getItemId(),
                                row.getNameWithOwner(),
                                receipt)))
                .toList();
    }
}
