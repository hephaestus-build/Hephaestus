package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryAlreadyMonitoredException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositoryExcludedFromWorkspacesException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories.SharedRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring.AvailableRepositoriesDTO.AvailableRepositoryDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring.ConnectionRepositoryDetailDTO.RepositoryEndingDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring.IncludeRepositoriesRequestDTO.RepositoryToIncludeDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.monitoring.IncludedRepositoriesDTO.IncludedRepositoryDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository.OldestWork;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What one GitHub connection includes. The repositories of the GitHub App are chosen in GitHub. Those of a token are
 * chosen here, and GitHub names a repository to a token only by its full name. Changes ask GitHub before
 * {@link WorkspaceRepositoryMonitorService} opens the transaction.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionRepositoryService {
    private static final String REPOSITORY = "GitHub repository";

    private final RecordedConnections connections;
    private final ActiveConnections active;
    private final GitHubRepositoryIdentityLookup lookup;
    private final ConnectedRepositoryRepository connected;
    private final WorkspaceRepositoryMonitorService monitoring;
    private final RepositoryRepository repositories;
    private final SharedRepositories sharing;
    private final RepositoryReadAccess access;

    @Transactional(readOnly = true)
    public ConnectionRepositoryListDTO list(long workspaceId, long connectionId, long accountId) {
        var connection = connection(workspaceId, connectionId);
        var imported = repositories.findMonitoredOnConnection(workspaceId, connectionId).stream()
                .collect(Collectors.toMap(Repository::getNativeId, Function.identity(), (first, _) -> first));
        var oldestWork = oldestWork(workspaceId, connectionId);
        var shared = sharing.list(workspaceId).stream()
                .collect(Collectors.toMap(SharedRepository::repositoryId, Function.identity()));
        var readable = access.confirmedFor(workspaceId, accountId);
        return new ConnectionRepositoryListDTO(
                connected.findByWorkspaceIdAndConnectionId(workspaceId, connectionId).stream()
                        .sorted(Comparator.comparing(
                                ConnectedRepository::getNameWithOwner, String.CASE_INSENSITIVE_ORDER))
                        .map(monitor -> {
                            var repository = imported.get(monitor.getNativeId());
                            return ConnectionRepositoryDTO.from(
                                            monitor,
                                            repository,
                                            repository == null ? null : oldestWork.get(repository.getId()),
                                            repository == null ? null : shared.get(repository.getId()),
                                            connection)
                                    .forReader(readable);
                        })
                        .toList(),
                isChosenInGitHub(connection));
    }

    @Transactional(readOnly = true)
    public ConnectionRepositoryDetailDTO one(long workspaceId, long connectionId, String nativeId, long accountId) {
        var connection = connection(workspaceId, connectionId);
        var monitor = number(nativeId)
                .flatMap(id -> connected.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspaceId, connectionId, id))
                .orElseThrow(() -> new EntityNotFoundException(REPOSITORY, nativeId));
        var repository = row(connection, monitor).forReader(access.confirmedFor(workspaceId, accountId));
        if (repository.repositoryId() == null) throw new EntityNotFoundException(REPOSITORY, nativeId);
        return new ConnectionRepositoryDetailDTO(repository, ending(monitor));
    }

    private RepositoryEndingDTO ending(ConnectedRepository monitor) {
        boolean readElsewhere = connected.findByWorkspaceId(monitor.getWorkspaceId()).stream()
                .anyMatch(other -> other.getConnectionId() != monitor.getConnectionId()
                        && other.getServerId() == monitor.getServerId()
                        && other.getNativeId().equals(monitor.getNativeId()));
        return readElsewhere
                ? new RepositoryEndingDTO(
                        List.of(),
                        List.of("Another connection still includes this repository, so its work stays in Hephaestus."))
                : new RepositoryEndingDTO(
                        List.of("github.issue", "github.pull_request"),
                        List.of(
                                "The work stays in GitHub.",
                                "Practice results and feedback about this work stay until their own retention ends."));
    }

    public AvailableRepositoriesDTO available(long workspaceId, long connectionId, String fullName) {
        requireChoosable(workspaceId, connectionId);
        return new AvailableRepositoriesDTO(active
                .findForRequests(workspaceId, connectionId)
                .flatMap(source -> lookup.resolve(workspaceId, source.fencingToken(), fullName.strip()))
                .filter(repository -> connected
                        .findOneByWorkspaceIdAndConnectionIdAndNativeId(
                                workspaceId, connectionId, repository.nativeId())
                        .isEmpty())
                .map(repository ->
                        new AvailableRepositoryDTO(Long.toString(repository.nativeId()), repository.fullPath()))
                .stream()
                .toList());
    }

    /**
     * A repository that GitHub does not show is refused alone. If GitHub does not answer, the request fails. Then the
     * repositories before it stay included, and a repeated request goes on after them.
     */
    public IncludedRepositoriesDTO include(
            WorkspaceContext workspace, long connectionId, List<RepositoryToIncludeDTO> wanted, long accountId) {
        var connection = requireChoosable(workspace.id(), connectionId);
        var readable = access.confirmedFor(workspace.id(), accountId);
        return new IncludedRepositoriesDTO(wanted.stream()
                .map(repository -> include(workspace, connection, repository, readable))
                .toList());
    }

    private IncludedRepositoryDTO include(
            WorkspaceContext workspace,
            RecordedConnection connection,
            RepositoryToIncludeDTO wanted,
            Set<Long> readable) {
        var nativeId = number(wanted.nativeId());
        String refusal = "GitHub does not show a repository with this ID and name to this connection.";
        if (nativeId.isPresent()
                && find(workspace.id(), connection, wanted.nativeId()).isEmpty()) {
            try {
                monitoring.addRepositoryToMonitor(
                        workspace.slug(),
                        connection.connectionId(),
                        wanted.name().strip(),
                        nativeId.get());
            } catch (EntityNotFoundException notShown) {
                return new IncludedRepositoryDTO(wanted.nativeId(), null, refusal);
            } catch (RepositoryExcludedFromWorkspacesException excluded) {
                refusal = "This instance keeps this repository out of workspaces.";
            } catch (RepositorySelectionChangedException changed) {
                refusal = "The connection changed while Hephaestus asked GitHub. Try again.";
            } catch (RepositoryAlreadyMonitoredException already) {
                // A request at the same time can have included it. If not, another one has the name.
                refusal =
                        "The connection still reads another repository under this name. Try again after the next sync.";
            }
        }
        var included = find(workspace.id(), connection, wanted.nativeId())
                .map(row -> row.forReader(readable))
                .orElse(null);
        return new IncludedRepositoryDTO(wanted.nativeId(), included, included == null ? refusal : null);
    }

    /**
     * Makes this connection the one that reviews and writes in the repository. The choice is undone in the row of
     * another connection. A repeated choice, and one for a repository that no other connection reads, changes nothing.
     */
    public ConnectionRepositoryDTO act(long workspaceId, long connectionId, String nativeId, long adminAccountId) {
        var connection = requireActive(workspaceId, connectionId);
        var before = find(workspaceId, connection, nativeId)
                .orElseThrow(() -> new EntityNotFoundException(REPOSITORY, nativeId));
        var readable = access.confirmedFor(workspaceId, adminAccountId);
        if (before.repositoryId() == null || !readable.contains(Long.parseLong(before.repositoryId()))) {
            throw new EntityNotFoundException(REPOSITORY, nativeId);
        }
        if (Boolean.TRUE.equals(before.acting())) return before;
        sharing.choose(workspaceId, Long.parseLong(before.repositoryId()), connectionId, adminAccountId);
        return find(workspaceId, connection, nativeId)
                .map(row -> row.forReader(readable))
                .orElseThrow(() -> new EntityNotFoundException(REPOSITORY, nativeId));
    }

    /** A repeated end changes nothing and is answered like the first one. */
    public void end(WorkspaceContext workspace, long connectionId, String nativeId, String version) {
        requireChoosable(workspace.id(), connectionId);
        var monitor = number(nativeId)
                .flatMap(id ->
                        connected.findOneByWorkspaceIdAndConnectionIdAndNativeId(workspace.id(), connectionId, id))
                .orElse(null);
        if (monitor == null) return;
        if (!ConnectionRepositoryDTO.version(monitor).equals(version)) throw new RepositorySelectionChangedException();
        try {
            monitoring.removeRepositoryFromMonitor(
                    workspace.slug(), connectionId, monitor.getNameWithOwner(), monitor.getId());
        } catch (EntityNotFoundException gone) {
            // Another request can have ended it. A repository with a new name is still there.
            if (connected
                    .findOneByWorkspaceIdAndConnectionIdAndNativeId(workspace.id(), connectionId, monitor.getNativeId())
                    .isPresent()) throw new RepositorySelectionChangedException(gone);
        }
    }

    private Optional<ConnectionRepositoryDTO> find(long workspaceId, RecordedConnection connection, String nativeId) {
        return number(nativeId)
                .flatMap(id -> connected.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                        workspaceId, connection.connectionId(), id))
                .map(monitor -> row(connection, monitor));
    }

    private ConnectionRepositoryDTO row(RecordedConnection connection, ConnectedRepository monitor) {
        var imported =
                repositories.findMonitoredOnConnection(monitor.getWorkspaceId(), monitor.getConnectionId()).stream()
                        .filter(repository -> monitor.getNativeId().equals(repository.getNativeId()))
                        .findFirst()
                        .orElse(null);
        var shared = imported == null
                ? null
                : sharing.list(monitor.getWorkspaceId()).stream()
                        .filter(repository -> repository.repositoryId() == imported.getId())
                        .findFirst()
                        .orElse(null);
        var oldestWork = imported == null
                ? null
                : oldestWork(monitor.getWorkspaceId(), monitor.getConnectionId())
                        .get(imported.getId());
        return ConnectionRepositoryDTO.from(monitor, imported, oldestWork, shared, connection);
    }

    private Map<Long, Instant> oldestWork(long workspaceId, long connectionId) {
        return repositories.findOldestWorkOnConnection(workspaceId, connectionId).stream()
                .collect(Collectors.toMap(OldestWork::getRepositoryId, OldestWork::getSince));
    }

    private RecordedConnection connection(long workspaceId, long connectionId) {
        return connections
                .find(workspaceId, connectionId)
                .filter(connection -> connection.kind().equals(IntegrationKind.GITHUB))
                .orElseThrow(() -> new EntityNotFoundException("GitHub connection", connectionId));
    }

    private RecordedConnection requireActive(long workspaceId, long connectionId) {
        var connection = connection(workspaceId, connectionId);
        if (connection.state() != ConnectionState.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This GitHub connection is not active. Connect GitHub again.");
        }
        return connection;
    }

    private RecordedConnection requireChoosable(long workspaceId, long connectionId) {
        var connection = requireActive(workspaceId, connectionId);
        if (isChosenInGitHub(connection)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "This connection uses the GitHub App. Choose its repositories in the settings of the app in GitHub.");
        }
        return connection;
    }

    static boolean isChosenInGitHub(RecordedConnection connection) {
        return connection.authMode() == AuthMode.INSTALLATION_APP;
    }

    /** Text that is no ID names no repository. */
    private static Optional<Long> number(String nativeId) {
        try {
            return Optional.of(Long.valueOf(nativeId));
        } catch (NumberFormatException noId) {
            return Optional.empty();
        }
    }
}
