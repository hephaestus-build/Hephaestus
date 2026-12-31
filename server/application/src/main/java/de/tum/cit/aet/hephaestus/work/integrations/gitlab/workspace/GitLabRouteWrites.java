package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.dto.GitLabProjectEventDTO.EVENT_PROJECT_DESTROY;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation.number;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation.text;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.EventConnections;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabEventPreparation.AdmittedRoute;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.events.RepositoryDeletedInToolEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.UnusedRepositories;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.RepositoryWithdrawnFromWorkspaceEvent;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * The write side of a route {@link GitLabEventPreparation} admitted: it holds the admitted connection for a handler's
 * write transaction ({@link #holdActive}), decides whether the admitted workspace may handle work on a stored
 * repository ({@link #admitRepository}), and stores and monitors the project a delivery names once GitLab reports it
 * inside the connected group ({@link #admitProject}).
 *
 * <p>The GitLab reads here happen outside any transaction; every write happens in a transaction that first holds the
 * connection's lifecycle lock, so a disconnect either happens before and nothing is written, or after.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabRouteWrites {

    private static final Logger log = LoggerFactory.getLogger(GitLabRouteWrites.class);

    private final GitLabRouteHold routeHold;
    private final EventConnections eventConnections;

    private final RepositoryRepository repositoryRepository;
    private final WorkspaceRepositoryMonitors monitors;
    private final GitLabRepositoryMonitors repositoryMonitors;
    private final GitLabProjectSyncService projectSyncService;
    private final SyncTargetProvider syncTargetProvider;
    private final TransactionTemplate transaction;
    private final GitLabProjectAdmission projectAdmission;
    private final RepositoryObservationStore observations;
    private final UnusedRepositories unusedRepositories;
    private final ApplicationEventPublisher events;

    public GitLabRouteWrites(
            GitLabRouteHold routeHold,
            EventConnections eventConnections,
            RepositoryRepository repositoryRepository,
            WorkspaceRepositoryMonitors monitors,
            GitLabRepositoryMonitors repositoryMonitors,
            GitLabProjectSyncService projectSyncService,
            SyncTargetProvider syncTargetProvider,
            PlatformTransactionManager transactionManager,
            GitLabProjectAdmission projectAdmission,
            RepositoryObservationStore observations,
            UnusedRepositories unusedRepositories,
            ApplicationEventPublisher events) {
        this.routeHold = routeHold;
        this.eventConnections = eventConnections;

        this.repositoryRepository = repositoryRepository;
        this.monitors = monitors;
        this.repositoryMonitors = repositoryMonitors;
        this.projectSyncService = projectSyncService;
        this.syncTargetProvider = syncTargetProvider;
        this.transaction = new TransactionTemplate(transactionManager);
        this.projectAdmission = projectAdmission;
        this.observations = observations;
        this.unusedRepositories = unusedRepositories;
        this.events = events;
    }

    /**
     * Locks the admitted connection for the rest of the caller's write transaction, the way every connection lifecycle
     * change does, and confirms everything the route was admitted for still holds, the webhook's authority included. A handler calls this before its
     * first write, so a disconnect either finishes first and the handler writes nothing, or waits until it is done.
     *
     * @throws ConnectionEndedException when the token that read GitLab for this delivery was replaced, when the group
     *     has another path now, or when the workspace is suspended
     */
    public boolean holdActive(AdmittedRoute route) {
        return holdActive(route, GitLabEventPreparation.currentRead());
    }

    /**
     * As {@link #holdActive(AdmittedRoute)}, for what {@code read} authorized. A new token, or a new path of the
     * group, ends the read but not the route. So the delivery fails, and the inbox delivers the event for a new read.
     * An event about work that names its project by the earlier path of the group is then outside the group: it is
     * skipped, and the next sync reads that work.
     */
    boolean holdActive(AdmittedRoute route, GitLabProjectAdmission.@Nullable ConnectionRead read) {
        boolean active = eventConnections.holds(route.proof());
        if (!active) {
            log.info("Skipped GitLab delivery: reason=connectionInactive, connectionId={}", route.connectionId());
            return false;
        }
        if (read != null
                && (!projectAdmission.held(read)
                        || !routeHold.isGroupAt(route.workspaceId(), route.connectionId(), route.groupPath()))) {
            throw new ConnectionEndedException(route.workspaceId());
        }
        return true;
    }

    /**
     * Whether the admitted workspace may handle work on {@code project}. Called inside the handler's write
     * transaction: the connection is held active, the project must be on the connection's GitLab instance and
     * inside its group, and the workspace must monitor it now. A monitor is only ever created where GitLab has just
     * reported the project ({@link #monitorIfAllowed}), so a monitor removed meanwhile, say by a transfer out of the
     * group, is never recreated from the shared row's old path.
     */
    public boolean admitProject(AdmittedRoute route, Project project) {
        return admits(route, project.getProviderId(), project.getId(), project.getPathWithNamespace());
    }

    /** As {@link #admitProject(AdmittedRoute, Project)}, for callers that still read the shared repositories. */
    public boolean admitRepository(AdmittedRoute route, Repository repository) {
        return admits(route, repository.getProviderId(), repository.getId(), repository.getNameWithOwner());
    }

    private boolean admits(AdmittedRoute route, Long providerId, long projectId, String path) {
        if (!holdActive(route)) {
            return false;
        }
        if (!Objects.equals(providerId, route.providerId()) || !route.contains(path)) {
            log.warn(
                    "Skipped GitLab delivery: reason=outsideConnectedGroup, connectionId={}, repoId={}",
                    route.connectionId(),
                    projectId);
            return false;
        }
        GitLabProjectAdmission.ProjectRead project = GitLabEventPreparation.currentProject();
        return project != null
                && project.repositoryId() == projectId
                && projectAdmission.hold(project)
                && routeHold.allows(route.groupPath(), path);
    }

    /**
     * Brings this workspace's monitor of {@code repository}, which GitLab has just reported inside the connected group,
     * in line with it, and monitors it when the policy allows and no monitor exists; called in the transaction that
     * stored it, holding the lifecycle lock.
     */
    private void monitorIfAllowed(AdmittedRoute route, Repository repository) {
        repositoryMonitors.monitorAllowed(workspace(route), route.connectionId(), List.of(repository));
    }

    /** This workspace's monitors of the exact provider project. */
    private List<RepositoryToMonitor> ownMonitors(AdmittedRoute route, long nativeId) {
        return monitors.monitorsOf(route.workspaceId(), route.connectionId(), nativeId);
    }

    private Workspace workspace(AdmittedRoute route) {
        return routeHold.workspace(route.workspaceId());
    }

    /**
     * Whether the project {@code payload} names, if any, is one GitLab reports inside the connected group, after storing
     * what GitLab reported. A created, renamed, moved or deleted project is looked up by its id, so a stale or invented
     * path cannot move it. A scoped access loss affects the receiving workspace. For a destroy event, a separate
     * check can establish that a project this route monitors is no longer publicly accessible.
     *
     * @param presentGroupPath the path that GitLab reports now for the ID of the connected group, empty when it reports
     *     no such group; asked only when a project seems to have left
     */
    boolean admitProject(
            AdmittedRoute route,
            JsonNode payload,
            GitLabProjectAdmission.ConnectionRead read,
            Supplier<Optional<String>> presentGroupPath,
            EventSteps attempt) {
        String eventName = text(payload, "event_name");
        if (eventName != null && eventName.startsWith("project_")) {
            Long nativeId = number(payload, "project_id");
            return nativeId != null
                    && admitProjectEvent(
                            route, nativeId, read, EVENT_PROJECT_DESTROY.equals(eventName), presentGroupPath, attempt);
        }
        JsonNode project = payload.path("project");
        String path = text(project, "path_with_namespace");
        if (path == null) {
            return true;
        }
        Long nativeId = number(project, "id");
        Long projectId = nativeId != null ? nativeId : number(payload, "project_id");
        if (!route.contains(path)) {
            log.warn("Skipped GitLab delivery: reason=outsideConnectedGroup, path={}", sanitizeForLog(path));
            return false;
        }
        // A stored project is trusted without asking GitLab only while this workspace monitors it: the shared row may
        // still hold a path its project was moved away from, and monitoring it again needs GitLab's word.
        Boolean monitoredKnown = transaction.execute(status -> holdActive(route, read)
                && projectId != null
                && projectAdmission.followed(route.workspaceId(), route.connectionId(), projectId)
                && monitors.monitorsPath(route.workspaceId(), route.connectionId(), path)
                && repositoryRepository
                        .findByNameWithOwnerAndProviderId(path, route.providerId())
                        .filter(known -> Objects.equals(projectId, known.getNativeId()))
                        .isPresent());
        if (Boolean.TRUE.equals(monitoredKnown)) {
            return true;
        }
        var metadata = projectAdmission.beginRepositoryReads(read);
        GitLabProjectResponse reported =
                projectSyncService.fetchProject(route.workspaceId(), path).orElse(null);
        if (reported == null
                || !route.contains(reported.fullPath())
                || (projectId != null && projectId != extractId(reported))) {
            log.info("Skipped GitLab delivery: reason=projectNotReported, connectionId={}", route.connectionId());
            return false;
        }
        String serverUrl = read.serverUrl();
        Boolean admitted = transaction.execute(status -> holdActive(route, read)
                && projectAdmission
                        .discover(
                                read,
                                extractId(reported),
                                Objects.requireNonNull(reported.fullPath()),
                                serverUrl,
                                () -> {
                                    if (!attempt.claim("gitlab.route.discover." + extractId(reported))) {
                                        return repositoryRepository
                                                .findByNativeIdAndProviderId(extractId(reported), route.providerId())
                                                .isPresent();
                                    }
                                    Optional<Repository> stored = projectSyncService.persistProject(
                                            reported, route.providerId(), metadata.forRepository(extractId(reported)));
                                    stored.ifPresent(repository -> monitorIfAllowed(route, repository));
                                    return stored.isPresent();
                                })
                        .orElse(false));
        return Boolean.TRUE.equals(admitted);
    }

    private boolean admitProjectEvent(
            AdmittedRoute route,
            long nativeId,
            GitLabProjectAdmission.ConnectionRead read,
            boolean destroy,
            Supplier<Optional<String>> presentGroupPath,
            EventSteps attempt) {
        var metadata = projectAdmission.beginRepositoryReads(read).forRepository(nativeId);
        final GitLabProjectResponse reported;
        try {
            reported = projectSyncService
                    .fetchProjectById(route.workspaceId(), nativeId)
                    .orElse(null);
        } catch (RepositoryNotFoundOnGitProviderException | WebClientResponseException e) {
            if (e instanceof WebClientResponseException refusal
                    && !(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                            instanceof ProviderReply.NotFound)) throw e;
            handleMissingProject(route, read, metadata, destroy, true, attempt);
            return false;
        }
        if (reported == null) {
            // GitLab lists no project that the token cannot read, so only its report of a deletion tells the two apart.
            handleMissingProject(route, read, metadata, destroy, !destroy, attempt);
            return false;
        }
        boolean inside = route.contains(reported.fullPath());
        boolean left = !inside && leftGroup(route, read, nativeId, reported.fullPath(), presentGroupPath);
        String serverUrl = read.serverUrl();
        Boolean applied = transaction.execute(status -> {
            if (!holdActive(route, read)) {
                return false;
            }
            if (!attempt.claim("gitlab.route.project." + nativeId)) {
                return repositoryRepository
                        .findByNativeIdAndProviderId(nativeId, route.providerId())
                        .filter(repository -> route.contains(repository.getNameWithOwner()))
                        .isPresent();
            }
            // The shared row may already carry another workspace's view of the move, so this workspace's monitor is
            // found by the project's id, not by the row's current path.
            Repository stored = inside
                    ? projectAdmission
                            .discover(
                                    read,
                                    nativeId,
                                    Objects.requireNonNull(reported.fullPath()),
                                    serverUrl,
                                    () -> projectSyncService
                                            .persistProject(reported, route.providerId(), metadata)
                                            .orElse(null))
                            .orElse(null)
                    : null;
            if (left) {
                removeProject(route, read, nativeId, lockForRemoval(route, nativeId), false);
            }
            if (stored == null) {
                return false;
            }
            monitorIfAllowed(route, stored);
            return true;
        });
        if (!inside) {
            log.info(
                    "Skipped GitLab project event: reason={}, projectId={}",
                    left ? "leftConnectedGroup" : "outsideKnownGroupPath",
                    nativeId);
        }
        return Boolean.TRUE.equals(applied);
    }

    /**
     * Whether GitLab says, for the ID of the group and the ID of the project, that the project is not below the group.
     * The stored path of the group proves nothing, because the group can have another one now. An answer that GitLab
     * cannot give throws, so the inbox delivers the event again.
     */
    private boolean leftGroup(
            AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            long nativeId,
            @Nullable String reportedPath,
            Supplier<Optional<String>> presentGroupPath) {
        if (reportedPath == null || read.originalMonitorsOf(nativeId).isEmpty()) return false;
        String group = presentGroupPath.get().orElse(null);
        if (group == null || GitLabProjectAdmission.contains(group, reportedPath)) return false;
        // The same path before and after the read of the group, so both answers describe one moment.
        return projectSyncService
                .fetchProjectById(route.workspaceId(), nativeId)
                .map(GitLabProjectResponse::fullPath)
                .filter(reportedPath::equals)
                .isPresent();
    }

    private void handleMissingProject(
            AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            ReadersRead metadata,
            boolean destroy,
            boolean unavailable,
            EventSteps attempt) {
        long nativeId = metadata.repositoryNativeId();
        var project = destroy && metadata.syncTargetId() != null && metadata.credential() != null
                ? repositoryRepository
                        .findByNativeIdAndProviderId(nativeId, route.providerId())
                        .flatMap(repository -> projectAdmission.capture(read, repository))
                        .filter(captured -> Objects.equals(metadata.syncTargetId(), captured.monitorId()))
                        .orElse(null)
                : null;
        Instant checkedAt = project == null ? null : observations.databaseTime();
        boolean missing = false;
        try {
            missing = checkedAt != null && projectSyncService.isPublicProjectMissing(read.serverUrl(), nativeId);
        } catch (RuntimeException e) {
            // GitLab reported the deletion and lists no such project. Whether others could read it does not keep the
            // work.
            if (unavailable) {
                deferPublicCheck(route, read, metadata, attempt, e);
                return;
            }
            log.info(
                    "Removed deleted project without its public check: projectId={}, error={}",
                    nativeId,
                    e.getClass().getSimpleName());
        }
        boolean publiclyMissing = missing;
        transaction.executeWithoutResult(status -> {
            String step = unavailable ? "gitlab.route.unavailable." : "gitlab.route.project.";
            if (!holdActive(route, read) || !attempt.claim(step + nativeId)) return;

            // The removal below needs its lock before the restriction writes the repository row.
            Optional<Long> removable = unavailable ? Optional.empty() : lockForRemoval(route, nativeId);
            // The scoped loss takes the repository observation lock first.
            if (unavailable) syncTargetProvider.recordRepositoryLoss(metadata);
            if (publiclyMissing && projectAdmission.hold(Objects.requireNonNull(project))) {
                var current = projectAdmission.beginRepositoryReads(read).forRepository(nativeId);
                if (Objects.equals(metadata.credential(), current.credential())
                        && Objects.equals(metadata.syncTargetId(), current.syncTargetId())) {
                    observations.restrictPublicAccess(
                            route.providerId(), project.repositoryId(), Objects.requireNonNull(checkedAt));
                }
            }
            if (!unavailable) removeProject(route, read, nativeId, removable, true);
        });
        log.info("Skipped GitLab project event: reason=projectNotReported, projectId={}", nativeId);
    }

    private void deferPublicCheck(
            AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            ReadersRead metadata,
            EventSteps attempt,
            RuntimeException failure) {
        long nativeId = metadata.repositoryNativeId();
        transaction.executeWithoutResult(status -> {
            if (holdActive(route, read) && attempt.claim("gitlab.route.public-check-retry." + nativeId)) {
                syncTargetProvider.recordRepositoryLoss(metadata);
            }
        });
        log.info(
                "Deferred public project check to scheduled sync: projectId={}, error={}",
                nativeId,
                failure.getClass().getSimpleName());
    }

    /** The stored repository of the project, locked for {@link #removeProject}. */
    private Optional<Long> lockForRemoval(AdmittedRoute route, long nativeId) {
        Optional<Long> repositoryId = repositoryRepository
                .findByNativeIdAndProviderId(nativeId, route.providerId())
                .map(Repository::getId);
        repositoryId.ifPresent(id -> unusedRepositories.lockForRemoval(List.of(id)));
        return repositoryId;
    }

    /**
     * Unlike a Stop, the workspace keeps no work of a project that left its group or that GitLab deleted, and no words of
     * it. A project that left can be in another connected group of the same workspace, so only this connection's work
     * goes. A deleted project can have been stopped before, and then it has work but no monitor. Each connected
     * group reports a deletion itself. An ended connection gets no report, and its work follows the rule of its end.
     */
    private void removeProject(
            AdmittedRoute route,
            GitLabProjectAdmission.ConnectionRead read,
            long nativeId,
            Optional<Long> lockedRepositoryId,
            boolean deleted) {
        List<Long> removed = ownMonitors(route, nativeId).stream()
                .map(RepositoryToMonitor::getId)
                .filter(id -> read.originalMonitors().values().stream().anyMatch(ids -> ids.contains(id)))
                .toList();
        if (removed.isEmpty() && !deleted) return;
        if (!deleted) {
            events.publishEvent(new RepositoryWithdrawnFromWorkspaceEvent(
                    route.workspaceId(),
                    route.connectionId(),
                    lockedRepositoryId.stream().toList()));
        }
        removed.forEach(syncTargetProvider::removeSyncTarget);
        if (deleted) {
            events.publishEvent(new RepositoryDeletedInToolEvent(
                    route.workspaceId(), route.connectionId(), route.providerId(), nativeId));
        }
        lockedRepositoryId.ifPresent(unusedRepositories::deleteIfUnused);
    }

    private static long extractId(GitLabProjectResponse project) {
        String id = project.id();
        return Long.parseLong(id.substring(id.lastIndexOf('/') + 1));
    }
}
