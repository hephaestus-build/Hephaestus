package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumerProperties;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenAnswer;
import de.tum.cit.aet.hephaestus.connections.provider.slack.credential.SlackTokenEndedEvent;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** A Slack removal notice only starts a check. Slack's answer about the stored token decides what happens. */
@Tag("unit")
class SlackBotTokenRevocationServiceTest extends BaseUnitTest {

    private static final long WORKSPACE = 42L;
    private static final String TEAM = "T1";
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.SLACK, WORKSPACE, TEAM, 7L);
    private static final BearerToken TOKEN = new BearerToken("xoxb-stored", null);
    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");

    /** The generations of the stored row when Slack judged its token. */
    private static final ConnectionFencingToken CHECKED = new ConnectionFencingToken(7L, IntegrationKind.SLACK, 2L, 3L);

    @Mock
    private ConnectionService connectionService;

    @Mock
    private ConnectionLifecycle connectionLifecycle;

    @Mock
    private ConnectionChangeLogWriter connectionChangeLogWriter;

    @Mock
    private RestoreBarrierHistory restore;

    @Mock
    private CredentialReader credentials;

    @Mock
    private SlackOAuthClient tokens;

    @Mock
    private Connection connection;

    @Mock
    private ConnectionProblemRecorder recorder;

    @Mock
    private ActiveWorkspaceIds workspaces;

    @BeforeEach
    void setUp() {
        lenient().when(connection.getId()).thenReturn(7L);
        lenient().when(connection.fencingToken()).thenReturn(CHECKED);
        lenient().when(connection.getState()).thenReturn(ConnectionState.ACTIVE);
        lenient().when(connection.getWorkspaceId()).thenReturn(WORKSPACE);
        lenient().when(connection.toRef()).thenReturn(REF);
        lenient()
                .when(connectionService.findByProviderAccountId(WORKSPACE, IntegrationKind.SLACK, TEAM))
                .thenReturn(Optional.of(connection));
        lenient().when(credentials.credentialsOf(connection)).thenReturn(Optional.of(TOKEN));
    }

    private SlackBotTokenRevocationService service() {
        return new SlackBotTokenRevocationService(
                connectionService,
                connectionLifecycle,
                connectionChangeLogWriter,
                restore,
                credentials,
                tokens,
                recorder,
                workspaces,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @ParameterizedTest
    @CsvSource({
        "app_uninstalled, APP_UNINSTALLED, slack-app_uninstalled-Ev1",
        "tokens_revoked, TOKENS_REVOKED, slack-tokens_revoked-Ev1"
    })
    void shouldEndTheConnectionAndTellTheAdminsForEitherNoticeWhenSlackSaysThatTheTokenEnded(
            String slackEvent, String eventType, String correlationId) {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(connectionLifecycle.uninstallFromProvider(eq(connection), any(), eq(CHECKED), any()))
                .thenReturn(true);

        uninstall(service(), slackEvent, "Ev1");

        var cause = ArgumentCaptor.forClass(ConnectionLifecycle.Cause.class);
        verify(connectionLifecycle)
                .uninstallFromProvider(
                        eq(connection),
                        cause.capture(),
                        eq(CHECKED),
                        eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        assertThat(cause.getValue().eventType()).isEqualTo(eventType);
        assertThat(cause.getValue().correlationId()).isEqualTo(correlationId);
        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    @Test
    void shouldCountTheDateFromTheReceiptOfTheNotice() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        var service = service();
        var received = NOW.minus(Duration.ofDays(9));

        inbox().dispatch(1L, 1, received, () -> {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                uninstall(service, "app_uninstalled", "EvReplayed");
            } finally {
                TransactionSynchronizationManager.setActualTransactionActive(false);
            }
        });

        verify(connectionLifecycle)
                .uninstallFromProvider(
                        eq(connection),
                        any(),
                        eq(CHECKED),
                        eq(received.plus(SlackBotTokenRevocationService.KEEP_DATA)));
    }

    /** The answer proves no removal, so no data gets an erasure date. The warning keeps the data unused until an answer. */
    @Test
    void shouldEndNothingAndWarnTheAdminsWhenSlackRefusesTheTokenAfterANoticeWithoutSayingThatItEnded() {
        when(tokens.check(TEAM, TOKEN))
                .thenReturn(new SlackOAuthClient.TokenCheck(SlackTokenAnswer.REFUSED, "org_login_required"));

        uninstall(service(), "app_uninstalled", "EvRefused");

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), true);
        verify(connectionChangeLogWriter)
                .recordSystemEvent(eq(WORKSPACE), eq(7L), eq("REMOVAL_NOT_CONFIRMED"), contains("org_login_required"));
        verifyNoMoreInteractions(recorder);
        verify(connectionLifecycle, never()).uninstallFromProvider(any(), any(), any(), any());
    }

    @Test
    void shouldAskAgainAboutARefusedTokenUntilSlackSaysThatItEnded() {
        refusedConnection();
        when(tokens.check(TEAM, TOKEN))
                .thenReturn(says(SlackTokenAnswer.REFUSED))
                .thenReturn(says(SlackTokenAnswer.ENDED));
        when(connectionLifecycle.uninstallFromProvider(eq(connection), any(), eq(CHECKED), any()))
                .thenReturn(true);
        var service = service();

        service.checkRefusedTokens();
        assertNothingEnded();

        service.checkRefusedTokens();
        verify(connectionLifecycle)
                .uninstallFromProvider(
                        eq(connection), any(), eq(CHECKED), eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    @Test
    void shouldTakeTheWarningBackWhenSlackAcceptsARefusedTokenAgain() {
        refusedConnection();
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().checkRefusedTokens();

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
        verify(connectionLifecycle, never()).uninstallFromProvider(any(), any(), any(), any());
    }

    @Test
    void shouldNotAskAboutATokenThatNobodyRefused() {
        refusedConnection();
        when(connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED)).thenReturn(false);

        service().checkRefusedTokens();

        verifyNoInteractions(tokens);
    }

    @Test
    void shouldNotAskWhileTheWorkspaceIsSuspended() {
        refusedConnection();
        when(workspaces.isActive(WORKSPACE)).thenReturn(false);

        service().checkRefusedTokens();

        verifyNoInteractions(tokens);
    }

    @Test
    void shouldAskAboutTheOtherWorkspacesWhenOneCheckFails() {
        refusedConnection();
        when(connectionService.findWorkspaceIdsWithConnection(IntegrationKind.SLACK, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE + 1, WORKSPACE));
        when(connectionService.findActive(WORKSPACE + 1, IntegrationKind.SLACK))
                .thenThrow(new IllegalStateException("unreadable"));
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().checkRefusedTokens();

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
    }

    @Test
    void shouldEndNothingAndRecordTheNoticeWhenSlackStillAcceptsTheToken() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        uninstall(service(), "app_uninstalled", "EvOld");

        verify(connectionChangeLogWriter)
                .recordSystemEvent(eq(WORKSPACE), eq(7L), eq("REMOVAL_NOT_CONFIRMED"), anyString());
        assertNothingEnded();
    }

    @Test
    void shouldAskAgainWhenSlackStillAcceptsTheTokenJustAfterTheNotice() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));
        var service = service();

        assertThatThrownBy(() -> inbox().dispatch(
                                1L, 1, NOW.minusSeconds(5), () -> uninstall(service, "app_uninstalled", "EvFresh")))
                .satisfies(failure ->
                        assertThat(TransientFailures.isTransient(failure)).isTrue());

        verifyNoInteractions(connectionChangeLogWriter);
        assertNothingEnded();
    }

    @Test
    void shouldEndNothingAndFailTheNoticeWhenSlackCannotAnswer() {
        when(tokens.check(TEAM, TOKEN)).thenThrow(new IllegalStateException("no answer"));
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvOutage"))
                .hasMessage("no answer");

        verifyNoInteractions(connectionChangeLogWriter);
        assertNothingEnded();
    }

    @Test
    void shouldEndNothingAndFailTheNoticeWhenNoTokenIsStored() {
        when(credentials.credentialsOf(connection)).thenReturn(Optional.empty());
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvNoToken"))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(tokens, connectionChangeLogWriter);
        assertNothingEnded();
    }

    @Test
    void shouldReportNothingWhenTheOtherNoticeAlreadyEndedTheConnection() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(connectionLifecycle.uninstallFromProvider(eq(connection), any(), eq(CHECKED), any()))
                .thenReturn(false);

        uninstall(service(), "tokens_revoked", "EvSecond");

        verifyNoInteractions(recorder);
    }

    @Test
    void shouldAskSlackNothingWhenTheWorkspaceHasNoConnectionToTheTeam() {
        when(connectionService.findByProviderAccountId(WORKSPACE, IntegrationKind.SLACK, TEAM))
                .thenReturn(Optional.empty());

        uninstall(service(), "app_uninstalled", "EvUnknown");

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldAskSlackNothingWhenTheConnectionAlreadyEnded() {
        when(connection.getState()).thenReturn(ConnectionState.DISCONNECTED);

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
        when(connection.getProviderAccountId()).thenReturn(TEAM);
        when(connection.getCredentialsGeneration()).thenReturn(3L);
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(connectionLifecycle.uninstallFromProvider(eq(connection), any(), eq(CHECKED), any()))
                .thenReturn(true);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        var cause = ArgumentCaptor.forClass(ConnectionLifecycle.Cause.class);
        verify(connectionLifecycle)
                .uninstallFromProvider(
                        eq(connection),
                        cause.capture(),
                        eq(CHECKED),
                        eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        assertThat(cause.getValue().eventType()).isEqualTo("TOKENS_REVOKED");
        assertThat(cause.getValue().correlationId()).isEqualTo("slack-token-ended-7-3");
        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    /** Also after the hold ended: the stored token stays the one that the restore brought back. */
    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void shouldEndNothingForAnEndedTokenFromBeforeARestore(long connectedAfterTheHold) {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getProviderAccountId()).thenReturn(TEAM);
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        when(connection.getActivatedAt())
                .thenReturn(NOW.plusSeconds(connectedAfterTheHold))
                .thenReturn(null);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        assertNothingEnded();
    }

    @Test
    void shouldEndAConnectionThatAnAdminMadeAfterTheRestore() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getProviderAccountId()).thenReturn(TEAM);
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        when(connection.getActivatedAt()).thenReturn(NOW.plusSeconds(1));
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(connectionLifecycle.uninstallFromProvider(eq(connection), any(), eq(CHECKED), any()))
                .thenReturn(true);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    @Test
    void shouldKeepTheConnectionAndTakeTheWarningBackWhenSlackAcceptsTheTokenThatACallCalledEnded() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(connection.getProviderAccountId()).thenReturn(TEAM);
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verifyNoInteractions(connectionChangeLogWriter);
        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
        verifyNoMoreInteractions(recorder);
        verify(connectionLifecycle, never()).uninstallFromProvider(any(), any(), any(), any());
    }

    @Test
    void shouldAskSlackOnceForAWorkspaceAtATimeAndAgainAfterAFailedCheck() {
        when(connectionService.findActive(anyLong(), eq(IntegrationKind.SLACK))).thenReturn(Optional.of(connection));
        when(connection.getProviderAccountId()).thenReturn(TEAM);
        var service = service();
        when(tokens.check(TEAM, TOKEN))
                .thenAnswer(_ -> {
                    service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
                    service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE + 1, TOKEN));
                    throw new IllegalStateException("no answer");
                })
                .thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
        verify(connectionService).findActive(WORKSPACE, IntegrationKind.SLACK);
        verify(connectionService).findActive(WORKSPACE + 1, IntegrationKind.SLACK);

        service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verify(connectionService, times(2)).findActive(WORKSPACE, IntegrationKind.SLACK);
        verify(connectionLifecycle, never()).uninstallFromProvider(any(), any(), any(), any());
    }

    @Test
    void shouldAskSlackNothingWhenAnotherTokenReplacedTheRefusedOne() {
        when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        // Not called while the stored token is compared first. Without it, the missing team would end the check.
        lenient().when(connection.getProviderAccountId()).thenReturn(TEAM);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, new BearerToken("xoxb-earlier", null)));

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    private void refusedConnection() {
        lenient()
                .when(connectionService.findWorkspaceIdsWithConnection(IntegrationKind.SLACK, ConnectionState.ACTIVE))
                .thenReturn(List.of(WORKSPACE));
        lenient()
                .when(connectionService.findActive(WORKSPACE, IntegrationKind.SLACK))
                .thenReturn(Optional.of(connection));
        lenient().when(connection.getProviderAccountId()).thenReturn(TEAM);
        lenient()
                .when(connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED))
                .thenReturn(true);
        lenient().when(workspaces.isActive(anyLong())).thenReturn(true);
    }

    private static SlackOAuthClient.TokenCheck says(SlackTokenAnswer answer) {
        return new SlackOAuthClient.TokenCheck(answer, null);
    }

    private static ProviderEventDispatch inbox() {
        var store = mock(ProviderEventStore.class);
        lenient().when(store.claimStep(anyLong(), anyInt(), any())).thenReturn(true);
        return new ProviderEventDispatch(
                store, mock(TransactionTemplate.class), mock(ProviderEventConsumerProperties.class));
    }

    /** The consumer runs each event in the scope of its workspace. */
    private static void uninstall(SlackBotTokenRevocationService service, String eventType, String eventId) {
        new IntegrationDispatchScope(WORKSPACE).call(() -> {
            service.onUninstall(TEAM, eventType, eventId);
            return null;
        });
    }

    private void assertNothingEnded() {
        verify(connectionLifecycle, never()).uninstallFromProvider(any(), any(), any(), any());
        verifyNoInteractions(recorder);
    }
}
