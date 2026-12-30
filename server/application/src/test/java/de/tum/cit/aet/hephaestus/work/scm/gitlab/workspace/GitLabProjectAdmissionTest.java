package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission.ConnectionRead;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission.ProjectRead;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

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

    @InjectMocks
    private GitLabProjectAdmission admission;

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
