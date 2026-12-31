package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabTokenValidationService;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Group;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.GroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabRepositorySelectionService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.AvailableProjectsDTO.AvailableProjectDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectionProjectDTO.GitLabProjectAction;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectionProjectDTO.GitLabProjectReading;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectionProjectDetailDTO.ProjectEndingDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.IncludeProjectsRequestDTO.ProjectToIncludeDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.IncludedProjectsDTO.IncludedProjectDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.work.scm.workspace.SharedRepositories;
import de.tum.cit.aet.hephaestus.work.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * What one GitLab connection includes: the projects that it reads, and the paused ones, whose work stays. Only a paused
 * project can end, and its end names the pause that the admin saw. It opens no transaction, because a change asks GitLab
 * first. {@link WorkspaceRepositoryMonitorService} and {@link GitLabStoppedProjectService} own the changes.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionProjectService {
    private static final String PROJECT = "GitLab project";

    private final RecordedConnections connections;
    private final ActiveConnections active;
    private final GitLabCalls gitlab;
    private final GitLabTokenValidationService listing;
    private final ConnectedProjectRepository connected;
    private final ProjectRepository projects;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final WorkspaceRepositoryMonitorService monitoring;
    private final GitLabStoppedProjectService stopped;
    private final GitLabRepositorySelectionService selection;
    private final WorkspaceSyncStates states;
    private final SharedRepositories sharing;

    public ConnectionProjectListDTO list(long workspaceId, long connectionId) {
        var connection = connection(workspaceId, connectionId);
        return new ConnectionProjectListDTO(
                rows(workspaceId, connection), !states.followsSelectedOnly(workspaceId, connectionId));
    }

    public ConnectionProjectListDTO includeNew(WorkspaceContext workspace, long connectionId, boolean newProjects) {
        requireActive(workspace.id(), connectionId);
        selection.updateGitLabRepositorySelection(
                workspace, connectionId, newProjects ? RepositorySelection.ALL : RepositorySelection.SELECTED);
        return list(workspace.id(), connectionId);
    }

    private List<ConnectionProjectDTO> rows(long workspaceId, RecordedConnection connection) {
        var read = connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connection.connectionId());
        var imported = read.isEmpty()
                ? List.<Project>of()
                : projects.findAllByProviderIdAndNativeIdIn(
                        read.getFirst().getProviderId(),
                        read.stream().map(ConnectedProject::getNativeId).toList());
        var byNativeId = imported.stream().collect(Collectors.toMap(Project::getNativeId, Function.identity()));
        var shared = sharing.list(workspaceId).stream()
                .collect(Collectors.toMap(SharedRepository::repositoryId, Function.identity()));
        return Stream.concat(
                        read.stream().map(project -> {
                            var stored = byNativeId.get(project.getNativeId());
                            return ConnectionProjectDTO.from(
                                    project, stored, stored == null ? null : shared.get(stored.getId()), connection);
                        }),
                        paused(workspaceId, connection))
                .sorted(Comparator.comparing(ConnectionProjectDTO::path, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private Stream<ConnectionProjectDTO> paused(long workspaceId, RecordedConnection connection) {
        return stopped.getStoppedProjects(workspaceId, connection.connectionId()).stream()
                .map(project -> ConnectionProjectDTO.paused(
                        Long.toString(project.nativeId()),
                        Long.toString(project.projectId()),
                        project.path(),
                        project.receipt().toString(),
                        List.of(GitLabProjectAction.RESUME, GitLabProjectAction.END)));
    }

    private Optional<ConnectionProjectDTO> find(long workspaceId, RecordedConnection connection, String nativeId) {
        return rows(workspaceId, connection).stream()
                .filter(project -> project.nativeId().equals(nativeId))
                .findFirst();
    }

    private ConnectionProjectDTO require(long workspaceId, RecordedConnection connection, String nativeId) {
        return find(workspaceId, connection, nativeId)
                .orElseThrow(() -> new EntityNotFoundException(PROJECT, nativeId));
    }

    public ConnectionProjectDetailDTO one(long workspaceId, long connectionId, String nativeId) {
        var project = require(workspaceId, connection(workspaceId, connectionId), nativeId);
        return new ConnectionProjectDetailDTO(project, ending(workspaceId, connectionId, project));
    }

    private ProjectEndingDTO ending(long workspaceId, long connectionId, ConnectionProjectDTO project) {
        // A connection has one server, and only a connection to the same one keeps the same project.
        var server = connection(workspaceId, connectionId).serverUrl();
        boolean readElsewhere = connected.findAllByWorkspaceId(workspaceId).stream()
                .filter(other -> other.getConnectionId() != connectionId
                        && project.nativeId().equals(Long.toString(other.getNativeId())))
                .anyMatch(other -> connections
                        .find(workspaceId, other.getConnectionId())
                        .filter(found -> found.isAt(server))
                        .isPresent());
        return readElsewhere
                ? new ProjectEndingDTO(
                        List.of(),
                        List.of("Another connection still includes this project, so its work stays in Hephaestus."))
                : new ProjectEndingDTO(
                        List.of("gitlab.issue", "gitlab.merge_request"),
                        List.of(
                                "The work stays in GitLab.",
                                "Practice results and feedback about this work stay until their own retention ends."));
    }

    /** @param groupId a group in Hephaestus that is in the group of the connection, or null for all of them */
    public AvailableProjectsDTO available(
            long workspaceId,
            long connectionId,
            @Nullable String query,
            @Nullable Long groupId,
            @Nullable String cursor) {
        var connection = requireActive(workspaceId, connectionId);
        var source = active.findForRequests(workspaceId, connectionId).orElseThrow(ConnectionProjectService::ended);
        var root = source.accountPath();
        if (root == null) throw ended();
        var group = groupId == null ? root : groupPath(workspaceId, connectionId, root, groupId);
        var included = rows(workspaceId, connection).stream()
                .map(ConnectionProjectDTO::nativeId)
                .collect(Collectors.toSet());
        try {
            var page = listing.listGroupProjects(
                    gitlab.ofWorkspace(workspaceId, source.fencingToken()), group, cursor, query);
            return new AvailableProjectsDTO(
                    page.content().stream()
                            .filter(project -> !included.contains(Long.toString(project.id())))
                            .map(project -> new AvailableProjectDTO(
                                    Long.toString(project.id()),
                                    project.fullPath(),
                                    ConnectionProjectDTO.groupOf(project.fullPath())))
                            .toList(),
                    page.nextCursor());
        } catch (ConnectionEndedException changed) {
            throw new RepositorySelectionChangedException(changed);
        }
    }

    private String groupPath(long workspaceId, long connectionId, String root, long groupId) {
        var held = workspaceGroups
                .findByWorkspaceIdAndConnectionId(workspaceId, connectionId)
                .flatMap(own -> groups.findById(own.getGroupId()))
                .map(Group::getProviderId);
        return groups.findById(groupId)
                .filter(group -> held.isPresent() && held.get().equals(group.getProviderId()))
                .map(Group::getFullPath)
                .filter(path -> path.equalsIgnoreCase(root) || GitLabTokenValidationService.isInside(root, path))
                .orElseThrow(() -> new EntityNotFoundException("GitLab group", groupId));
    }

    /**
     * A project that GitLab does not show is refused alone. If GitLab does not answer, the request fails. Then the
     * projects before it stay included, and a repeated request goes on after them.
     */
    public IncludedProjectsDTO include(
            WorkspaceContext workspace, long connectionId, List<ProjectToIncludeDTO> wanted) {
        var connection = requireActive(workspace.id(), connectionId);
        return new IncludedProjectsDTO(wanted.stream()
                .map(project -> {
                    var refusal = read(
                            workspace,
                            connection,
                            project.nativeId(),
                            project.path().strip());
                    var included = find(workspace.id(), connection, project.nativeId())
                            .filter(row -> row.state() != GitLabProjectReading.PAUSED)
                            .orElse(null);
                    return new IncludedProjectDTO(project.nativeId(), included, included == null ? refusal : null);
                })
                .toList());
    }

    /**
     * Includes the project, also one that is paused.
     *
     * @return why the project is not read, if it is not
     */
    private String read(WorkspaceContext workspace, RecordedConnection connection, String nativeId, String path) {
        String notShown = "GitLab does not show a project with this ID and path to this connection.";
        var id = number(nativeId);
        if (id.isEmpty()
                || connected.existsByWorkspaceIdAndConnectionIdAndNativeId(
                        workspace.id(), connection.connectionId(), id.get())) {
            return notShown;
        }
        try {
            monitoring.addRepositoryToMonitor(workspace.slug(), connection.connectionId(), path, id.get());
            return "The project was paused or ended at the same time. Reload and try again.";
        } catch (EntityNotFoundException unknown) {
            return notShown;
        } catch (RepositoryExcludedFromWorkspacesException excluded) {
            return "This instance keeps this project out of workspaces.";
        } catch (RepositorySelectionChangedException changed) {
            return "The connection changed while Hephaestus asked GitLab. Try again.";
        } catch (RepositoryAlreadyMonitoredException already) {
            // A request at the same time can have included it. If not, another one has the path.
            return "The connection still reads another project under this path. Try again after the next sync.";
        }
    }

    /** A pause keeps the work. A repeated change is answered like the first one. */
    public ConnectionProjectDTO pause(WorkspaceContext workspace, long connectionId, String nativeId, boolean paused) {
        var connection = requireActive(workspace.id(), connectionId);
        var before = require(workspace.id(), connection, nativeId);
        if (paused == (before.state() == GitLabProjectReading.PAUSED)) return before;
        if (paused) {
            stop(workspace, connectionId, before);
            // Nothing of a project is kept before its first import, and then it leaves the list.
            return find(workspace.id(), connection, nativeId)
                    .orElseGet(() -> ConnectionProjectDTO.paused(
                            nativeId, before.projectId(), before.path(), before.version(), List.of()));
        }
        var refusal = read(workspace, connection, nativeId, before.path());
        return find(workspace.id(), connection, nativeId)
                .filter(row -> row.state() != GitLabProjectReading.PAUSED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, refusal));
    }

    private void stop(WorkspaceContext workspace, long connectionId, ConnectionProjectDTO project) {
        try {
            monitoring.removeRepositoryFromMonitor(
                    workspace.slug(), connectionId, project.path(), Long.valueOf(project.version()));
        } catch (EntityNotFoundException gone) {
            // Another request can have stopped it. A project with a new path is still there.
            if (connected.existsByWorkspaceIdAndConnectionIdAndNativeId(
                    workspace.id(), connectionId, Long.parseLong(project.nativeId()))) {
                throw new RepositorySelectionChangedException(gone);
            }
        }
    }

    /**
     * Makes this connection the one that reviews and writes in the project. The choice is undone in the row of another
     * connection. A repeated choice, and one for a project that no other connection reads, changes nothing.
     */
    public ConnectionProjectDTO act(long workspaceId, long connectionId, String nativeId, long adminAccountId) {
        var connection = requireActive(workspaceId, connectionId);
        var before = require(workspaceId, connection, nativeId);
        if (before.state() == GitLabProjectReading.PAUSED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This project is paused in this connection. Resume it first.");
        }
        if (before.acting() || before.projectId() == null) return before;
        sharing.choose(workspaceId, Long.parseLong(before.projectId()), connectionId, adminAccountId);
        return require(workspaceId, connection, nativeId);
    }

    /** A repeated end changes nothing and is answered like the first one. */
    public void end(WorkspaceContext workspace, long connectionId, String nativeId, String version) {
        var connection = requireActive(workspace.id(), connectionId);
        var project = find(workspace.id(), connection, nativeId).orElse(null);
        if (project == null) return;
        if (!project.can().contains(GitLabProjectAction.END)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Hephaestus still reads this project. Pause it first, then end it.");
        }
        if (!project.version().equals(version)) throw new RepositorySelectionChangedException();
        if (project.state() == GitLabProjectReading.PAUSED) {
            stopped.removeStoppedProject(
                    workspace.id(), connectionId, Long.parseLong(nativeId), UUID.fromString(version));
        } else {
            stop(workspace, connectionId, project);
        }
    }

    private RecordedConnection connection(long workspaceId, long connectionId) {
        return connections
                .find(workspaceId, connectionId)
                .filter(connection -> connection.kind().equals(IntegrationKind.GITLAB))
                .orElseThrow(() -> new EntityNotFoundException("GitLab connection", connectionId));
    }

    private RecordedConnection requireActive(long workspaceId, long connectionId) {
        var connection = connection(workspaceId, connectionId);
        if (connection.state() != ConnectionState.ACTIVE) throw ended();
        return connection;
    }

    private static ResponseStatusException ended() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "This GitLab connection is not active. Connect GitLab again.");
    }

    /** Text that is no ID names no project. */
    private static Optional<Long> number(String nativeId) {
        try {
            return Optional.of(Long.valueOf(nativeId));
        } catch (NumberFormatException noId) {
            return Optional.empty();
        }
    }
}
