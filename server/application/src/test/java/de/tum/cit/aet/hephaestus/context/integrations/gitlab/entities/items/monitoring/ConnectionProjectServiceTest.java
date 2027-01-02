package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.SharedRepositories;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGroupProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGroupProjects.GroupProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.ConnectionProjectDTO.GitLabProjectAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.ConnectionProjectDTO.GitLabProjectReading;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService.KeptProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

/** What a request for the projects of a GitLab connection changes, with the owners of the changes as stand-ins. */
class ConnectionProjectServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long CONNECTION = 2;
    private static final long PROVIDER = 3;
    private static final long NATIVE = 700;
    private static final String PATH = "ase/course/exercise";
    private static final UUID RECEIPT = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Mock
    private RecordedConnections connections;

    @Mock
    private ActiveConnections active;

    @Mock
    private GitLabCalls gitlab;

    @Mock
    private GitLabGroupProjects listing;

    @Mock
    private ConnectedProjectRepository connected;

    @Mock
    private ProjectRepository projects;

    @Mock
    private GroupRepository groups;

    @Mock
    private WorkspaceGroupRepository workspaceGroups;

    @Mock
    private WorkspaceRepositoryMonitorService monitoring;

    @Mock
    private GitLabStoppedProjectService stopped;

    @Mock
    private GitLabRepositorySelectionService selection;

    @Mock
    private WorkspaceSyncStates states;

    @Mock
    private SharedRepositories sharing;

    private ConnectionProjectService service;

    private final List<ConnectedProject> read = new ArrayList<>();
    private final List<KeptProject> kept = new ArrayList<>();
    private final WorkspaceContext workspace =
            new WorkspaceContext(WORKSPACE, "ase", "ASE", null, null, Set.of(), WorkspaceKind.TEAM);

    @BeforeEach
    void connect() {
        service = new ConnectionProjectService(
                connections,
                new AvailableProjects(active, gitlab, listing, groups, workspaceGroups),
                connected,
                projects,
                monitoring,
                stopped,
                selection,
                states,
                sharing);
        lenient()
                .when(connections.find(WORKSPACE, CONNECTION))
                .thenReturn(Optional.of(new RecordedConnection(
                        CONNECTION,
                        IntegrationKind.GITLAB,
                        ConnectionState.ACTIVE,
                        AuthMode.ACCESS_TOKEN,
                        ServerAddress.of("https://gitlab.example.test"),
                        null)));
        lenient()
                .when(connected.findAllByWorkspaceIdAndConnectionId(WORKSPACE, CONNECTION))
                .thenReturn(read);
        lenient()
                .when(connected.existsByWorkspaceIdAndConnectionIdAndNativeId(WORKSPACE, CONNECTION, NATIVE))
                .thenAnswer(_ -> !read.isEmpty());
        lenient().when(stopped.getStoppedProjects(WORKSPACE, CONNECTION)).thenReturn(kept);
    }

    @Test
    void shouldEndAProjectOnlyAfterAPauseAndWithTheVersionOfThatPause() {
        read(true);
        var reading = row();
        assertThat(reading.can()).containsExactly(GitLabProjectAction.PAUSE);
        assertConflict(() -> service.end(workspace, CONNECTION, reading.nativeId(), reading.version()));

        doAnswer(_ -> {
                    read.clear();
                    kept.add(new KeptProject(NATIVE, 9, 8, PATH, RECEIPT));
                    return null;
                })
                .when(monitoring)
                .removeRepositoryFromMonitor("ase", CONNECTION, PATH, 5L);
        var paused = service.pause(workspace, CONNECTION, reading.nativeId(), true);
        assertThat(paused.state()).isEqualTo(GitLabProjectReading.PAUSED);
        assertThat(paused.can()).containsExactly(GitLabProjectAction.RESUME, GitLabProjectAction.END);

        assertConflict(() -> service.end(workspace, CONNECTION, reading.nativeId(), reading.version()));
        verify(stopped, never()).removeStoppedProject(anyLong(), anyLong(), anyLong(), any());
        service.end(workspace, CONNECTION, reading.nativeId(), paused.version());
        verify(stopped).removeStoppedProject(WORKSPACE, CONNECTION, NATIVE, RECEIPT);

        kept.clear();
        service.end(workspace, CONNECTION, reading.nativeId(), paused.version());
    }

    @Test
    void shouldEndAProjectWithoutAPauseBeforeItsFirstImport() {
        read(false);
        var project = row();
        assertThat(project.can()).containsExactly(GitLabProjectAction.END);
        service.end(workspace, CONNECTION, project.nativeId(), project.version());
        verify(monitoring).removeRepositoryFromMonitor("ase", CONNECTION, PATH, 5L);
    }

    @Test
    void shouldKeepAProjectPausedThatGitLabDoesNotShowAnymore() {
        kept.add(new KeptProject(NATIVE, 9, 8, PATH, RECEIPT));
        doThrow(new EntityNotFoundException("Repository", PATH))
                .when(monitoring)
                .addRepositoryToMonitor("ase", CONNECTION, PATH, NATIVE);
        assertConflict(() -> service.pause(workspace, CONNECTION, Long.toString(NATIVE), false));
        assertThat(row().state()).isEqualTo(GitLabProjectReading.PAUSED);
    }

    @Test
    void shouldNotLetAPausedProjectAct() {
        kept.add(new KeptProject(NATIVE, 9, 8, PATH, RECEIPT));
        assertConflict(() -> service.act(WORKSPACE, CONNECTION, Long.toString(NATIVE), 4));
        verify(sharing, never()).choose(anyLong(), anyLong(), any(), anyLong());
    }

    @Test
    void shouldNameNoStoredErrorInTheReason() {
        read(true).setRecentSyncError("Could not read the issue Salary plan");
        assertThat(row().state()).isEqualTo(GitLabProjectReading.FAILED);
        assertThat(row().toString()).doesNotContain("Salary plan");
    }

    @Test
    void shouldOfferOnlyWhatTheConnectionNeitherReadsNorPaused() {
        kept.add(new KeptProject(NATIVE, 9, 8, PATH, RECEIPT));
        source();
        when(listing.listGroupProjects(any(), anyString(), any(), any()))
                .thenReturn(new CursorPageDTO<>(
                        List.of(new GroupProject(NATIVE, PATH), new GroupProject(701L, "ase/course/solution")), "2"));
        var page = service.available(WORKSPACE, CONNECTION, null, null, null);
        assertThat(page.content()).containsExactly(new AvailableProjectDTO("701", "ase/course/solution", "ase/course"));
        assertThat(page.nextCursor()).isEqualTo("2");
    }

    @Test
    void shouldFindOnlyAGroupInsideTheGroupOfTheConnection() {
        source();
        when(workspaceGroups.findByWorkspaceIdAndConnectionId(WORKSPACE, CONNECTION))
                .thenReturn(Optional.of(new WorkspaceGroup(30, WORKSPACE, CONNECTION)));
        group(30, PROVIDER, "ase");
        group(31, PROVIDER, "ase/course");
        group(32, PROVIDER, "asecret/course");
        group(33, PROVIDER + 1, "ase/course");
        when(listing.listGroupProjects(any(), anyString(), any(), any()))
                .thenReturn(new CursorPageDTO<>(List.of(), null));

        service.available(WORKSPACE, CONNECTION, null, 31L, null);
        verify(listing).listGroupProjects(any(), eq("ase/course"), any(), any());
        assertThatThrownBy(() -> service.available(WORKSPACE, CONNECTION, null, 32L, null))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.available(WORKSPACE, CONNECTION, null, 33L, null))
                .isInstanceOf(EntityNotFoundException.class);
    }

    private ConnectionProjectDTO row() {
        return service.list(WORKSPACE, CONNECTION).projects().getFirst();
    }

    private ConnectedProject read(boolean imported) {
        var project = new ConnectedProject();
        project.setId(5L);
        project.setWorkspaceId(WORKSPACE);
        project.setConnectionId(CONNECTION);
        project.setServerId(PROVIDER);
        project.setNativeId(NATIVE);
        project.setPathWithNamespace(PATH);
        read.add(project);
        if (imported) {
            var stored = new Project();
            ReflectionTestUtils.setField(stored, "id", 9L);
            ReflectionTestUtils.setField(stored, "nativeId", NATIVE);
            when(projects.findAllByServerIdAndNativeIdIn(PROVIDER, List.of(NATIVE)))
                    .thenReturn(List.of(stored));
        }
        return project;
    }

    private void source() {
        when(active.findForRequests(WORKSPACE, CONNECTION))
                .thenReturn(Optional.of(new ActiveConnection(
                        new ConnectionFencingToken(CONNECTION, IntegrationKind.GITLAB, 1, 1),
                        1,
                        AuthMode.ACCESS_TOKEN,
                        ServerAddress.of("https://gitlab.example.test"),
                        null,
                        null,
                        "ase",
                        null,
                        Set.of(),
                        false,
                        null,
                        7L,
                        false)));
    }

    private void group(long id, long provider, String path) {
        var group = new Group();
        ReflectionTestUtils.setField(group, "id", id);
        ReflectionTestUtils.setField(group, "serverId", provider);
        group.setFullPath(path);
        when(groups.findById(id)).thenReturn(Optional.of(group));
    }

    private static void assertConflict(ThrowingCallable change) {
        assertThatThrownBy(change)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }
}
