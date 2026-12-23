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
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumerProperties;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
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
import org.jspecify.annotations.Nullable;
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
    private static final BearerToken TOKEN = new BearerToken("xoxb-stored", null);
    private static final Instant NOW = Instant.parse("2026-11-03T12:00:00Z");

    /** The generations of the stored row when Slack judged its token. */
    private static final ConnectionFencingToken CHECKED = new ConnectionFencingToken(7L, IntegrationKind.SLACK, 2L, 3L);

    private static final StoredConnection CONNECTION = connection(CHECKED, TEAM, null);

    @Mock
    private StoredConnectionQuery connections;

    @Mock
    private ProviderUninstalls uninstalls;

    @Mock
    private RestoreBarrierHistory restore;

    @Mock
    private CredentialReader credentials;

    @Mock
    private SlackOAuthClient tokens;

    @Mock
    private ConnectionProblemRecorder recorder;

    @Mock
    private ActiveWorkspaceIds workspaces;

    @BeforeEach
    void setUp() {
        lenient().when(connections.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(CONNECTION));
        lenient().when(credentials.findBearerToken(CONNECTION)).thenReturn(Optional.of(TOKEN));
    }

    private SlackBotTokenRevocationService service() {
        return new SlackBotTokenRevocationService(
                connections,
                uninstalls,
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
        when(uninstalls.recordRefusedCredential(eq(WORKSPACE), eq(CHECKED), any(), any()))
                .thenReturn(true);

        uninstall(service(), slackEvent, "Ev1");

        var report = ArgumentCaptor.forClass(ProviderUninstalls.Report.class);
        verify(uninstalls)
                .recordRefusedCredential(
                        eq(WORKSPACE),
                        eq(CHECKED),
                        report.capture(),
                        eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        assertThat(report.getValue().eventType()).isEqualTo(eventType);
        assertThat(report.getValue().correlationId()).isEqualTo(correlationId);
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

        verify(uninstalls)
                .recordRefusedCredential(
                        eq(WORKSPACE), eq(CHECKED), any(), eq(received.plus(SlackBotTokenRevocationService.KEEP_DATA)));
    }

    /** The answer proves no removal, so no data gets an erasure date. The warning keeps the data unused until an answer. */
    @Test
    void shouldEndNothingAndWarnTheAdminsWhenSlackRefusesTheTokenAfterANoticeWithoutSayingThatItEnded() {
        when(tokens.check(TEAM, TOKEN))
                .thenReturn(new SlackOAuthClient.TokenCheck(SlackTokenAnswer.REFUSED, "org_login_required"));

        uninstall(service(), "app_uninstalled", "EvRefused");

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), true);
        verify(uninstalls).recordUnconfirmed(eq(WORKSPACE), eq(7L), contains("org_login_required"));
        verifyNoMoreInteractions(recorder);
        verify(uninstalls, never()).recordRefusedCredential(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAskAgainAboutARefusedTokenUntilSlackSaysThatItEnded() {
        refusedConnection();
        when(tokens.check(TEAM, TOKEN))
                .thenReturn(says(SlackTokenAnswer.REFUSED))
                .thenReturn(says(SlackTokenAnswer.ENDED));
        when(uninstalls.recordRefusedCredential(eq(WORKSPACE), eq(CHECKED), any(), any()))
                .thenReturn(true);
        var service = service();

        service.checkRefusedTokens();
        assertNothingEnded();

        service.checkRefusedTokens();
        verify(uninstalls)
                .recordRefusedCredential(
                        eq(WORKSPACE), eq(CHECKED), any(), eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    @Test
    void shouldTakeTheWarningBackWhenSlackAcceptsARefusedTokenAgain() {
        refusedConnection();
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().checkRefusedTokens();

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
        verify(uninstalls, never()).recordRefusedCredential(anyLong(), any(), any(), any());
    }

    @Test
    void shouldNotAskAboutATokenThatNobodyRefused() {
        refusedConnection();
        when(connections.findCredentialRefusedSince(WORKSPACE, IntegrationKind.SLACK))
                .thenReturn(Optional.empty());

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
        when(connections.findActiveWorkspaceIds(IntegrationKind.SLACK)).thenReturn(List.of(WORKSPACE + 1, WORKSPACE));
        when(connections.findCredentialRefusedSince(WORKSPACE + 1, IntegrationKind.SLACK))
                .thenThrow(new IllegalStateException("unreadable"));
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().checkRefusedTokens();

        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
    }

    @Test
    void shouldEndNothingAndRecordTheNoticeWhenSlackStillAcceptsTheToken() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        uninstall(service(), "app_uninstalled", "EvOld");

        verify(uninstalls).recordUnconfirmed(eq(WORKSPACE), eq(7L), anyString());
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

        verifyNoInteractions(uninstalls);
        assertNothingEnded();
    }

    @Test
    void shouldEndNothingAndFailTheNoticeWhenSlackCannotAnswer() {
        when(tokens.check(TEAM, TOKEN)).thenThrow(new IllegalStateException("no answer"));
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvOutage"))
                .hasMessage("no answer");

        verifyNoInteractions(uninstalls);
        assertNothingEnded();
    }

    @Test
    void shouldEndNothingAndFailTheNoticeWhenNoTokenIsStored() {
        when(credentials.findBearerToken(CONNECTION)).thenReturn(Optional.empty());
        var service = service();

        assertThatThrownBy(() -> uninstall(service, "app_uninstalled", "EvNoToken"))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(tokens, uninstalls);
        assertNothingEnded();
    }

    @Test
    void shouldReportNothingWhenTheOtherNoticeAlreadyEndedTheConnection() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(uninstalls.recordRefusedCredential(eq(WORKSPACE), eq(CHECKED), any(), any()))
                .thenReturn(false);

        uninstall(service(), "tokens_revoked", "EvSecond");

        verifyNoInteractions(recorder);
    }

    /** The workspace can use another team by now. Its credential is not read for this notice. */
    @Test
    void shouldAskSlackNothingWhenTheActiveConnectionIsToAnotherTeam() {
        when(connections.findActive(WORKSPACE, IntegrationKind.SLACK))
                .thenReturn(Optional.of(
                        connection(new ConnectionFencingToken(8L, IntegrationKind.SLACK, 1L, 1L), "T2", null)));

        uninstall(service(), "app_uninstalled", "EvUnknown");

        verifyNoInteractions(tokens, credentials);
        assertNothingEnded();
    }

    @Test
    void shouldAskSlackNothingWhenTheConnectionAlreadyEnded() {
        when(connections.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.empty());

        uninstall(service(), "tokens_revoked", "EvSecond");

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldFailWithoutTheWorkspaceOfTheEvent() {
        var service = service();

        assertThatThrownBy(() -> service.onUninstall(TEAM, "app_uninstalled", "EvNoWorkspace", EventAttempt.none()))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    @Test
    void shouldEndTheConnectionWithoutANoticeWhenSlackConfirmsThatTheRefusedTokenEnded() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(uninstalls.recordRefusedCredential(eq(WORKSPACE), eq(CHECKED), any(), any()))
                .thenReturn(true);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        var report = ArgumentCaptor.forClass(ProviderUninstalls.Report.class);
        verify(uninstalls)
                .recordRefusedCredential(
                        eq(WORKSPACE),
                        eq(CHECKED),
                        report.capture(),
                        eq(NOW.plus(SlackBotTokenRevocationService.KEEP_DATA)));
        assertThat(report.getValue().eventType()).isEqualTo("TOKENS_REVOKED");
        assertThat(report.getValue().correlationId()).isEqualTo("slack-token-ended-7-3");
        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    /** Also after the hold ended: the stored token stays the one that the restore brought back. */
    @ParameterizedTest
    @ValueSource(longs = {-1, 0})
    void shouldEndNothingForAnEndedTokenFromBeforeARestore(long connectedAfterTheHold) {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        activated(NOW.plusSeconds(connectedAfterTheHold));
        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
        activated(null);
        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        assertNothingEnded();
    }

    @Test
    void shouldEndAConnectionThatAnAdminMadeAfterTheRestore() {
        when(restore.lastHeldSince()).thenReturn(Optional.of(NOW));
        activated(NOW.plusSeconds(1));
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ENDED));
        when(uninstalls.recordRefusedCredential(eq(WORKSPACE), eq(CHECKED), any(), any()))
                .thenReturn(true);

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verify(recorder).reportEnded(7L, WORKSPACE);
    }

    @Test
    void shouldKeepTheConnectionAndTakeTheWarningBackWhenSlackAcceptsTheTokenThatACallCalledEnded() {
        when(tokens.check(TEAM, TOKEN)).thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verifyNoInteractions(uninstalls);
        verify(recorder).observeCredential(IntegrationKind.SLACK, WORKSPACE, TOKEN.token(), false);
        verifyNoMoreInteractions(recorder);
        verify(uninstalls, never()).recordRefusedCredential(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAskSlackOnceForAWorkspaceAtATimeAndAgainAfterAFailedCheck() {
        var service = service();
        when(tokens.check(TEAM, TOKEN))
                .thenAnswer(_ -> {
                    service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
                    service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE + 1, TOKEN));
                    throw new IllegalStateException("no answer");
                })
                .thenReturn(says(SlackTokenAnswer.ACCEPTED));

        service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));
        verify(connections).findActive(WORKSPACE, IntegrationKind.SLACK);
        verify(connections).findActive(WORKSPACE + 1, IntegrationKind.SLACK);

        service.onEndedToken(new SlackTokenEndedEvent(WORKSPACE, TOKEN));

        verify(connections, times(2)).findActive(WORKSPACE, IntegrationKind.SLACK);
        verify(uninstalls, never()).recordRefusedCredential(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAskSlackNothingWhenAnotherTokenReplacedTheRefusedOne() {
        service().onEndedToken(new SlackTokenEndedEvent(WORKSPACE, new BearerToken("xoxb-earlier", null)));

        verifyNoInteractions(tokens);
        assertNothingEnded();
    }

    private static StoredConnection connection(
            ConnectionFencingToken generations, String team, @Nullable Instant activatedAt) {
        return new StoredConnection(WORKSPACE, generations, true, new SlackConfig(team, null, null), true, activatedAt);
    }

    private void activated(@Nullable Instant at) {
        var connection = connection(CHECKED, TEAM, at);
        when(connections.findActive(WORKSPACE, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        when(credentials.findBearerToken(connection)).thenReturn(Optional.of(TOKEN));
    }

    private void refusedConnection() {
        lenient()
                .when(connections.findActiveWorkspaceIds(IntegrationKind.SLACK))
                .thenReturn(List.of(WORKSPACE));
        lenient()
                .when(connections.findCredentialRefusedSince(WORKSPACE, IntegrationKind.SLACK))
                .thenReturn(Optional.of(NOW));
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
            service.onUninstall(TEAM, eventType, eventId, EventAttempt.none());
            return null;
        });
    }

    private void assertNothingEnded() {
        verify(uninstalls, never()).recordRefusedCredential(anyLong(), any(), any(), any());
        verifyNoInteractions(recorder);
    }
}
