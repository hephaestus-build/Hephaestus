package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.consumer.DeliveryInbox;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventConsumerProperties;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.workspaces.handler.IntegrationDispatchScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A Slack removal notice only starts a check. Slack's answer about the stored token decides what happens. */
@Tag("unit")
class SlackUninstallServiceTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final String TEAM = "T1";
    private static final IntegrationRef REF = new IntegrationRef(IntegrationKind.SLACK, WORKSPACE, TEAM);
    private static final BearerToken TOKEN = new BearerToken("xoxb-stored", null);
    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");

    /** The generations of the stored row when Slack judged its token. */
    private static final ConnectionService.CredentialFence CHECKED = new ConnectionService.CredentialFence(7L, 3L, 2L);

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ConnectionQueries queries;

    @Mock
    private ConnectionCommands connectionCommands;

    @Mock
    private ConnectionMetadataQuery metadata;

    @Mock
    private RestoreBarrierHistory restore;

    @Mock
    private CredentialReader credentials;

    @Mock
    private SlackTokenCheck tokens;

    @Mock
    private ConnectionStrategy connectionStrategy;

    @Mock
    private Connection connection;

    @Mock
    private IntegrationAttention attention;

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();

    @BeforeEach
    void setUp() {
        lenient().when(connectionStrategy.kind()).thenReturn(IntegrationKind.SLACK);
        lenient().when(connection.getId()).thenReturn(7L);
        lenient().when(connection.getCredentialsGeneration()).thenReturn(3L);
        lenient().when(connection.getLifecycleGeneration()).thenReturn(2L);
        lenient().when(connection.getState()).thenReturn(IntegrationState.ACTIVE);
        lenient().when(connectionService.findReferenced(REF)).thenReturn(Optional.of(connection));
        lenient().when(credentials.credentialsOf(connection)).thenReturn(Optional.of(TOKEN));
    }

    private SlackUninstallService service() {
        return service(List.of(connectionStrategy));
    }

    private SlackUninstallService service(List<ConnectionStrategy> strategies) {
        return new SlackUninstallService(
                connectionService,
                queries,
                connectionCommands,
                metadata,
                restore,
                credentials,
                tokens,
                strategies,
                attention,
                journal,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void shouldRequireExactlyOneSlackStrategy() {
        assertThatThrownBy(() -> service(List.of())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service(List.of(connectionStrategy, connectionStrategy)))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "app_uninstalled, APP_UNINSTALLED, slack-app_uninstalled-Ev1",
        "tokens_revoked, TOKENS_REVOKED, slack-tokens_revoked-Ev1"
    })
    void shouldEraseAndTellTheAdminsForEitherNoticeWhenSlackRefusesTheToken(
            String slackEvent, String eventType, String correlationId) {
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(true);
        when(connectionService.uninstallFromProvider(eq(connection), any(), eq(CHECKED)))
                .thenReturn(Optional.of(connection));

        uninstall(service(), slackEvent, "Ev1");

        var request = ArgumentCaptor.forClass(ConnectionService.TransitionRequest.class);
        verify(connectionService).uninstallFromProvider(eq(connection), request.capture(), eq(CHECKED));
        assertThat(request.getValue().next()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(request.getValue().eventType()).isEqualTo(eventType);
        assertThat(request.getValue().correlationId()).isEqualTo(correlationId);
        verify(connectionStrategy).eraseLocalData(REF);
        verify(attention).reportEnded(7L, WORKSPACE);
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED, Map.of("workspaceId", WORKSPACE, "connectionId", 7L)));
    }

    @Test
    void shouldEraseNothingAndRecordTheNoticeWhenSlackStillAcceptsTheToken() {
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(false);

        uninstall(service(), "app_uninstalled", "EvOld");

        verify(connectionCommands).recordSystemEvent(eq(connection), eq("REMOVAL_NOT_CONFIRMED"), anyString());
        assertNothingEnded();
    }

    @Test
    void shouldAskAgainWhenSlackStillAcceptsTheTokenJustAfterTheNotice() {
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(false);
        var service = service();
        var inbox = new DeliveryInbox(
                mock(ProviderEventStore.class),
                mock(TransactionTemplate.class),
                mock(ProviderEventConsumerProperties.class));

        assertThatThrownBy(() -> inbox.dispatch(
                        1L, 1, NOW.minusSeconds(5), () -> uninstall(service, "app_uninstalled", "EvFresh")))
                .satisfies(failure ->
                        assertThat(TransientFailures.isTransient(failure)).isTrue());

        verifyNoInteractions(connectionCommands);
        assertNothingEnded();
    }

    @Test
    void shouldEraseNothingAndFailTheNoticeWhenSlackCannotAnswer() {
        when(tokens.isRevoked(TEAM, TOKEN)).thenThrow(new IllegalStateException("no answer"));
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvOutage"))
                .hasMessage("no answer");

        verifyNoInteractions(connectionCommands);
        assertNothingEnded();
    }

    @Test
    void shouldEraseNothingAndFailTheNoticeWhenNoTokenIsStored() {
        when(credentials.credentialsOf(connection)).thenReturn(Optional.empty());
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvNoToken"))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(tokens, connectionCommands);
        assertNothingEnded();
    }

    @Test
    void shouldReportAndEraseNothingWhenTheOtherNoticeAlreadyEndedTheConnection() {
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(true);
        when(connectionService.uninstallFromProvider(eq(connection), any(), eq(CHECKED)))
                .thenReturn(Optional.empty());

        uninstall(service(), "tokens_revoked", "EvSecond");

        verify(connectionStrategy, never()).eraseLocalData(any());
        verifyNoInteractions(attention);
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void shouldPropagateFailedErasureToTheTransaction() {
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(true);
        when(connectionService.uninstallFromProvider(eq(connection), any(), eq(CHECKED)))
                .thenReturn(Optional.of(connection));
        doThrow(new IllegalStateException("erase failed"))
                .when(connectionStrategy)
                .eraseLocalData(REF);
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvErase"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("erase failed");
        verifyNoInteractions(attention);
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void shouldAskSlackNothingWhenTheWorkspaceHasNoConnectionToTheTeam() {
        when(connectionService.findReferenced(REF)).thenReturn(Optional.empty());

        uninstall(service(), "app_uninstalled", "EvUnknown");

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldAskSlackNothingWhenTheConnectionAlreadyEnded() {
        when(connection.getState()).thenReturn(IntegrationState.UNINSTALLED);

        uninstall(service(), "tokens_revoked", "EvSecond");

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldFailWithoutTheWorkspaceOfTheEvent() {
        var service = service();

        assertThatThrownBy(() -> service.onUninstall(TEAM, "app_uninstalled", "EvNoWorkspace"))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldEndTheConnectionWithoutANoticeWhenSlackConfirmsThatTheRefusedTokenEnded() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getInstanceKey()).thenReturn(TEAM);
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(true);
        when(connectionService.uninstallFromProvider(eq(connection), any(), eq(CHECKED)))
                .thenReturn(Optional.of(connection));

        service().onEndedToken(WORKSPACE, TOKEN);

        var request = ArgumentCaptor.forClass(ConnectionService.TransitionRequest.class);
        verify(connectionService).uninstallFromProvider(eq(connection), request.capture(), eq(CHECKED));
        assertThat(request.getValue().eventType()).isEqualTo("TOKENS_REVOKED");
        assertThat(request.getValue().correlationId()).isEqualTo("slack-token-ended-7-3");
        verify(connectionStrategy).eraseLocalData(REF);
        verify(attention).reportEnded(7L, WORKSPACE);
    }

    /** Also after the hold ended: the stored token stays the one that the restore brought back. */
    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void shouldOnlyWarnAboutAnEndedTokenFromBeforeARestore(long connectedAfterTheHold) {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        when(metadata.latestAuthorization(WORKSPACE, 7L))
                .thenReturn(Optional.of(NOW.plusSeconds(connectedAfterTheHold)))
                .thenReturn(Optional.empty());

        service().onEndedToken(WORKSPACE, TOKEN);
        service().onEndedToken(WORKSPACE, TOKEN);

        verify(attention, times(2)).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), true);
        verifyNoMoreInteractions(attention);
        verifyNoInteractions(tokens);
        verify(connectionService, never()).uninstallFromProvider(any(), any(), any());
        verify(connectionStrategy, never()).eraseLocalData(any());
    }

    @Test
    void shouldEndAConnectionThatAnAdminMadeAfterTheRestore() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getInstanceKey()).thenReturn(TEAM);
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        when(metadata.latestAuthorization(WORKSPACE, 7L)).thenReturn(Optional.of(NOW.plusSeconds(1)));
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(true);
        when(connectionService.uninstallFromProvider(eq(connection), any(), eq(CHECKED)))
                .thenReturn(Optional.of(connection));

        service().onEndedToken(WORKSPACE, TOKEN);

        verify(connectionStrategy).eraseLocalData(REF);
    }

    @Test
    void shouldKeepTheConnectionWhenSlackAcceptsTheTokenThatACallCalledEnded() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getInstanceKey()).thenReturn(TEAM);
        when(tokens.isRevoked(TEAM, TOKEN)).thenReturn(false);

        service().onEndedToken(WORKSPACE, TOKEN);

        verifyNoInteractions(connectionCommands);
        assertNothingEnded();
    }

    @Test
    void shouldAskSlackNothingWhenAnotherTokenReplacedTheRefusedOne() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        // Not called while the stored token is compared first. Without it, the missing team would end the check.
        lenient().when(connection.getInstanceKey()).thenReturn(TEAM);

        service().onEndedToken(WORKSPACE, new BearerToken("xoxb-earlier", null));

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    /** The consumer runs each event in the scope of its workspace. */
    private static void uninstall(SlackUninstallService service, String eventType, String eventId) {
        new IntegrationDispatchScope(WORKSPACE).call(() -> {
            service.onUninstall(TEAM, eventType, eventId);
            return null;
        });
    }

    private void assertNothingEnded() {
        verify(connectionService, never()).uninstallFromProvider(any(), any(), any());
        verify(connectionStrategy, never()).eraseLocalData(any());
        verifyNoInteractions(attention);
        assertThat(journal.facts()).isEmpty();
    }
}
