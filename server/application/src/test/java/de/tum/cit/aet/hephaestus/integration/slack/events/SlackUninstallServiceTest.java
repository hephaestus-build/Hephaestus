package de.tum.cit.aet.hephaestus.integration.slack.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IntegrationAttentionService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.slack.connect.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

/**
 * Uninstall-routing unit tests: an {@code app_uninstalled}/{@code tokens_revoked} event flips the Slack
 * Connection to UNINSTALLED and then runs the disconnect's erase; an unknown team is a safe no-op.
 */
@Tag("unit")
class SlackUninstallServiceTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final String TEAM = "T1";
    private static final IntegrationRef REF = new IntegrationRef(IntegrationKind.SLACK, WORKSPACE, TEAM);

    @Mock
    private SlackWorkspaceResolver workspaceResolver;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private SlackConnectionStrategy connectionStrategy;

    @Mock
    private Connection connection;

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();

    private SlackUninstallService service() {
        // A connection that a transition returns is persisted, so it has its id.
        lenient().when(connection.getId()).thenReturn(7L);
        return new SlackUninstallService(
                workspaceResolver,
                connectionService,
                connectionStrategy,
                mock(IntegrationAttentionService.class),
                journal);
    }

    private static Stream<Arguments> eventTypeMapping() {
        return Stream.of(
                Arguments.of("app_uninstalled", "Ev1", "APP_UNINSTALLED", "slack-app_uninstalled-Ev1"),
                Arguments.of("tokens_revoked", "Ev2", "TOKENS_REVOKED", "slack-tokens_revoked-Ev2"));
    }

    @ParameterizedTest(name = "{0} maps to eventType {2}")
    @MethodSource("eventTypeMapping")
    void eventTypeMapsToConnectionTransition(
            String slackEventType, String eventId, String expectedEventType, String expectedCorrelationId) {
        when(workspaceResolver.resolveWorkspaceIdForUninstall(TEAM)).thenReturn(Optional.of(WORKSPACE));
        when(connectionService.findReferenced(REF)).thenReturn(Optional.of(connection));
        lenient().when(connectionService.transition(eq(connection), any())).thenReturn(connection);

        service().onUninstall(TEAM, slackEventType, eventId);

        ArgumentCaptor<ConnectionService.TransitionRequest> captor =
                ArgumentCaptor.forClass(ConnectionService.TransitionRequest.class);
        verify(connectionService).transition(eq(connection), captor.capture());
        assertThat(captor.getValue().next()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(captor.getValue().eventType()).isEqualTo(expectedEventType);
        assertThat(captor.getValue().correlationId()).isEqualTo(expectedCorrelationId);
    }

    @Test
    void shouldEraseWhatADisconnectErasesWhenTheAppIsUninstalled() {
        when(workspaceResolver.resolveWorkspaceIdForUninstall(TEAM)).thenReturn(Optional.of(WORKSPACE));
        when(connectionService.findReferenced(REF)).thenReturn(Optional.of(connection));
        lenient().when(connectionService.transition(eq(connection), any())).thenReturn(connection);

        service().onUninstall(TEAM, "app_uninstalled", "Ev1");

        verify(connectionStrategy).eraseLocalData(REF);
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", WORKSPACE, "connectionId", 7L)));
    }

    @Test
    void shouldDisconnectAndRecordAConnectionSuspendedAfterItResolved() {
        when(workspaceResolver.resolveWorkspaceIdForUninstall(TEAM)).thenReturn(Optional.of(WORKSPACE));
        // The team's connection in any state, not only an active one, so a suspension after resolving cannot hide it.
        when(connectionService.findReferenced(REF)).thenReturn(Optional.of(connection));
        when(connectionService.transition(eq(connection), any())).thenReturn(connection);

        service().onUninstall(TEAM, "app_uninstalled", "Ev1");

        verify(connectionService).transition(eq(connection), any());
        verify(connectionStrategy).eraseLocalData(REF);
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", WORKSPACE, "connectionId", 7L)));
    }

    @Test
    void unknownTeam_isNoOp() {
        when(workspaceResolver.resolveWorkspaceIdForUninstall(TEAM)).thenReturn(Optional.empty());

        service().onUninstall(TEAM, "app_uninstalled", "Ev1");

        verify(connectionService, never()).transition(any(), any());
        verifyNoInteractions(connectionStrategy);
    }
}
