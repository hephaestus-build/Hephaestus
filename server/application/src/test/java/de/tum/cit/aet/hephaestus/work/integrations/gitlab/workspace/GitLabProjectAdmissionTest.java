package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ConnectionRead;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.Spy;

/** The other rules of the class need rows and locks, so the integration tier has them. */
class GitLabProjectAdmissionTest extends BaseUnitTest {
    private static final long WORKSPACE_ID = 1L;
    private static final ProjectRead START = new ProjectRead(
            new ConnectionRead(
                    token(10L, 2L, 5L),
                    WORKSPACE_ID,
                    41L,
                    "https://gitlab.example",
                    "acme",
                    Map.of("id:7", Set.of(3L))),
            4L,
            7L,
            3L);

    @Mock
    private ActiveGitLabStops stops;

    @Mock
    private ProjectRepository projects;

    @Mock
    private ConnectedProjectRepository connected;

    @Mock
    private ConnectionLocks locks;

    @Mock
    private SyncRunFence fence;

    @Spy
    private PassThroughTransactionTemplate transactions = new PassThroughTransactionTemplate();

    @Mock
    private OwnerScope owners;

    private GitLabProjectAdmission admission;

    @BeforeEach
    void setUp() {
        admission = new GitLabProjectAdmission(
                locks,
                fence,
                stops,
                projects,
                connected,
                mock(),
                transactions,
                mock(),
                mock(),
                new GitLabConnectionReads(stops, connected),
                owners);
    }

    @Test
    void shouldKeepTheProjectGrantForEventsAndRepairInsideTheWrite() {
        var connection = START.connection();
        connected(connection.fencingToken());
        when(locks.share(WORKSPACE_ID, connection.fencingToken())).thenReturn(true);
        var project = new Project();
        project.setId(START.repositoryId());
        project.setPathWithNamespace("acme/repo");
        project.setNativeId(START.nativeId());
        project.setProviderId(connection.providerId());
        when(projects.findById(START.repositoryId())).thenReturn(Optional.of(project));
        when(connected.findIdCovering(WORKSPACE_ID, connection.connectionId(), START.repositoryId()))
                .thenReturn(Optional.of(START.monitorId()));

        doAnswer(invocation -> {
                    var value = invocation.callRealMethod();
                    // A transaction listener can still ask for the source after the write returns.
                    assertThat(WorkReadTarget.connectionId(WORKSPACE_ID)).isEqualTo(connection.connectionId());
                    return value;
                })
                .when(transactions)
                .execute(any());
        assertThat(admission.write(START, () -> WorkReadTarget.connectionId(WORKSPACE_ID)))
                .contains(connection.connectionId());
        verify(fence).check();
        verify(owners).keepWorkspaceJob(WORKSPACE_ID);
        assertThat(WorkReadTarget.connectionId(WORKSPACE_ID)).isNull();
        assertThatThrownBy(() ->
                        WorkReadTarget.withConnection(WORKSPACE_ID, 11L, () -> admission.write(START, () -> true)))
                .isInstanceOf(ConnectionEndedException.class);
    }

    @Test
    void shouldGoOnWithARenewedToken() {
        connected(token(10L, 2L, 6L));

        var renewed = admission.renewed(START);

        assertThat(renewed.connection().fencingToken()).isEqualTo(token(10L, 2L, 6L));
        assertThat(renewed)
                .usingRecursiveComparison()
                .ignoringFields("connection.fencingToken")
                .isEqualTo(START);
    }

    @Test
    void shouldEndAfterADisconnectAReconnectOrAnotherConnection() {
        assertEnded();
        connected(token(10L, 3L, 5L));
        assertEnded();
        connected(token(11L, 2L, 5L));
        assertEnded();
    }

    private void assertEnded() {
        assertThatThrownBy(() -> admission.renewed(START)).isInstanceOf(ConnectionEndedException.class);
    }

    private void connected(ConnectionFencingToken token) {
        when(stops.find(WORKSPACE_ID, 10L))
                .thenReturn(Optional.of(
                        new ActiveGitLabStops.StoppedProjects(token, "https://gitlab.example", "acme", List.of())));
    }

    private static ConnectionFencingToken token(long connectionId, long lifecycle, long credential) {
        return new ConnectionFencingToken(connectionId, IntegrationKind.GITLAB, lifecycle, credential);
    }
}
