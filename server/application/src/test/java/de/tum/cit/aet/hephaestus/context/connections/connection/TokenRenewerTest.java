package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.testconfig.InstanceWebhooksFixture.changesWhen;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Look;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.NoAnswer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal.Renewal;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

/** What one check decides. The integration test proves the locks, the transactions and the stored rows. */
@Tag("unit")
class TokenRenewerTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long CONNECTION = 5L;
    private static final Instant NOW = Instant.parse("2026-12-22T03:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private static final String TOKEN = "glpat-stored";
    private static final Duration LONGEST_RENEWAL = Duration.ofMinutes(2);

    @Mock
    private ConnectionService connections;

    @Mock
    private ReplaceToken replaceToken;

    @Mock
    private ConnectionChangeLogWriter changeLogWriter;

    @Mock
    private TokenRenewal renewal;

    @Mock
    private ConnectionProblemRecorder problems;

    @Mock
    private SilentModeQuery silentMode;

    @Mock
    private SharedTokens sharedTokens;

    private Connection connection;

    @BeforeEach
    void connect() {
        lenient().when(renewal.kind()).thenReturn(IntegrationKind.GITLAB);
        connection = connection(null);
    }

    @Test
    void shouldAskGitLabNothingWhenTheWorkspaceHasNoActiveConnection() {
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.empty());

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).look(any());
        verifyNoInteractions(problems);
    }

    @Test
    void shouldAskGitLabNothingWhenTheConnectionHasNoToken() {
        when(connections.findAccessToken(WORKSPACE, CONNECTION)).thenReturn(Optional.empty());

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).look(any());
        verifyNoInteractions(problems);
    }

    @Test
    void shouldAskGitLabNothingWhileAnotherServerChecksTheToken() {
        renewer(7, ClusterLocks.held()).check(WORKSPACE, renewal);

        verify(renewal, never()).look(any());
        verifyNoInteractions(problems);
    }

    @Test
    void shouldStoreThatATokenNeverExpires() {
        when(renewal.look(any())).thenReturn(new Look.Accepted(null, null));

        renewer(7).check(WORKSPACE, renewal);

        assertThat(((GitLabConfig) connection.getConfig()).tokenMetadata())
                .isEqualTo(new TokenMetadata(null, NOW, null));
        verify(problems).observeCredential(WORKSPACE, connection.fencingToken(), NOW, false);
        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, true);
        verify(renewal, never()).renew(any(), any());
    }

    @Test
    void shouldOnlyReportAnExpiringTokenWhenRotationIsOff() {
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));

        renewer(0).check(WORKSPACE, renewal);

        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
        verify(renewal, never()).renew(any(), any());
    }

    @Test
    void shouldNotReportATokenThatExpiresAfterTheThreshold() {
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY.plusDays(8), null));

        renewer(7).check(WORKSPACE, renewal);

        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, true);
        verify(renewal, never()).renew(any(), any());
    }

    @Test
    void shouldReportARefusedTokenAsRefusedAlsoWhenItWasExpiring() {
        connection = connection(new TokenMetadata(TODAY, NOW, null));
        when(renewal.look(any())).thenReturn(new NoAnswer(true, 401));

        renewer(7).check(WORKSPACE, renewal);

        verify(problems).observeCredential(WORKSPACE, connection.fencingToken(), NOW, true);
        verify(problems, never()).report(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void shouldReportNothingAboutTheTokenWhenGitLabFails() {
        when(renewal.look(any())).thenReturn(new NoAnswer(false, 503));

        renewer(7).check(WORKSPACE, renewal);

        verifyNoInteractions(problems);
    }

    @Test
    void shouldNotRenewATokenThatAnotherWorkspaceHoldsToo() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenAnswer(comparison -> {
            ConnectionFixtures.report(connection, ConnectionProblemType.CREDENTIAL_SHARED, NOW);
            return Set.of(CONNECTION);
        });

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).renew(any(), any());
        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
    }

    /** Another connection could hold the same token, and nobody would know. */
    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void shouldNotRenewATokenThatWasNotCompared(boolean compared, boolean named) {
        if (named) ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(compared ? Set.of(CONNECTION) : Set.of());

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).renew(any(), any());
        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
    }

    @Test
    void shouldReportAnExpiringTokenThatCouldNotBeCompared() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenThrow(new IllegalStateException("database unavailable"));

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).renew(any(), any());
        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
    }

    /** The provider can have stored the new token, so the answer is lost and not a refusal. */
    @Test
    void shouldRecordAnUncertainRenewalWhenTheToolFailsInAnUnexpectedWay() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        when(renewal.renew(any(), eq(TODAY.plusDays(90)))).thenThrow(new IllegalStateException("a fault"));

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, times(1)).renew(any(), any());
        verify(changeLogWriter)
                .recordSystemEvent(eq(WORKSPACE), eq(CONNECTION), eq("GITLAB_TOKEN_ROTATION_UNCERTAIN"), any());
        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
        verifyNoInteractions(replaceToken);
        // The request can still run, so no other server renews the token now.
        assertThat(connection.getCredentialsRenewalSentAt()).isEqualTo(NOW);
    }

    @Test
    void shouldReportTheExpiringTokenAndNoUncertainRenewalWhenALimitStoppedIt() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        when(renewal.renew(any(), any())).thenReturn(new Renewal.Limited());

        renewer(7).check(WORKSPACE, renewal);

        verify(problems).report(CONNECTION, WORKSPACE, ConnectionProblemType.CREDENTIAL_EXPIRING, false);
        verify(changeLogWriter, never()).recordSystemEvent(anyLong(), anyLong(), any(), any());
        verifyNoInteractions(replaceToken);
        assertThat(connection.getCredentialsRenewalSentAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReplaceBothTokensOnlyForTheOriginalAppAndGeneration(boolean sameApp) {
        UUID app = UUID.randomUUID();
        var original = new OAuthToken(app, "access", "refresh", NOW.plusSeconds(60));
        var updated = new OAuthToken(sameApp ? app : UUID.randomUUID(), "next", "rotated", NOW.plusSeconds(86401));
        ConnectionFixtures.nameToken(connection, original.refreshToken());
        var fence = connection.fencingToken();
        when(connections.findAccessToken(WORKSPACE, CONNECTION)).thenReturn(Optional.of(original));
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        when(renewal.renew(any(), any())).thenAnswer(call -> {
            TokenRenewal.Token input = call.getArgument(0);
            assertThat(input.credential()).isEqualTo(original);
            return new Renewal.Renewed(updated);
        });
        if (sameApp) {
            when(replaceToken.replace(eq(WORKSPACE), eq(updated), eq(fence), any()))
                    .thenReturn(Optional.of(new BearerTokenReplacement(connection, true)));
        }

        renewer(7).check(WORKSPACE, renewal);

        if (sameApp) verify(replaceToken).replace(eq(WORKSPACE), eq(updated), eq(fence), any());
        else verifyNoInteractions(replaceToken);
    }

    @Test
    void shouldSendNoRenewalWhenItsTimeCannotBeStored() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        doThrow(new IllegalStateException("database unavailable"))
                .when(changeLogWriter)
                .holdLifecycleLock(WORKSPACE, CONNECTION);

        assertThatThrownBy(() -> renewer(7).check(WORKSPACE, renewal)).hasMessage("database unavailable");

        verify(renewal, never()).renew(any(), any());
    }

    /** Both can happen after the look: the lock ends with its database connection, and it does not hold a person back. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSendNoRenewalWhenTheTokenWasReplacedOrAnotherServerRenewsIt(boolean replaced) {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenAnswer(comparison -> {
            if (replaced) {
                connection.setCredentials(new BearerToken("glpat-new", null), mock(CredentialBundleConverter.class));
            } else {
                connection.recordRenewalSent(NOW);
            }
            return Set.of(CONNECTION);
        });

        renewer(7).check(WORKSPACE, renewal);

        verify(renewal, never()).renew(any(), any());
        assertThat(connection.getCredentialsRenewalSentAt()).isEqualTo(replaced ? null : NOW);
        verifyNoInteractions(problems);
    }

    @Test
    void shouldAskAgainAboutARenewalWithoutAResultWhileTheProviderDoesNotAnswer() {
        connection = connection(new TokenMetadata(TODAY, NOW, null));
        Instant sentAt = NOW.minus(LONGEST_RENEWAL);
        connection.recordRenewalSent(sentAt);
        when(renewal.look(any())).thenReturn(new NoAnswer(false, 503));
        var renewer = renewer(7);

        renewer.check(WORKSPACE, renewal);

        verify(renewal).look(any());
        assertThat(connection.getCredentialsRenewalSentAt()).isEqualTo(sentAt);
        assertThat(renewer.isDue(WORKSPACE, CONNECTION, renewal)).isTrue();
        verify(changeLogWriter, never()).recordSystemEvent(anyLong(), anyLong(), any(), any());
    }

    /** The lock ended with its database connection, and another server sent a renewal while this one waited. */
    @Test
    void shouldLeaveTheRenewalOfAnotherServerWhenItsOwnIsRefused() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        Instant other = NOW.plusSeconds(180);
        when(renewal.renew(any(), any())).thenAnswer(request -> {
            connection.recordRenewalSent(other);
            return new NoAnswer(true, 401);
        });

        renewer(7).check(WORKSPACE, renewal);

        assertThat(connection.getCredentialsRenewalSentAt()).isEqualTo(other);
    }

    /** The next check of every token renews it, so a provider that is too slow does not get a renewal every 5 minutes. */
    @Test
    void shouldEndARenewalWithoutAResultWhenTheProviderStillAcceptsTheToken() {
        connection.recordRenewalSent(NOW.minus(LONGEST_RENEWAL));
        when(renewal.look(any())).thenReturn(new Look.Accepted(TODAY, null));

        renewer(7).check(WORKSPACE, renewal);

        assertThat(connection.getCredentialsRenewalSentAt()).isNull();
        verify(renewal, never()).renew(any(), any());
        verify(changeLogWriter, never()).recordSystemEvent(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldWaitForTheCheckOfEveryTokenWhenATokenWasSeen() {
        connection = connection(new TokenMetadata(null, NOW, null));

        assertThat(renewer(7).isDue(WORKSPACE, CONNECTION, renewal)).isFalse();
    }

    @Test
    void shouldLookAtANewTokenOnlyOnceWhenTheProviderDoesNotAnswer() {
        when(renewal.look(any())).thenReturn(new NoAnswer(false, 503));
        var renewer = renewer(7);
        assertThat(renewer.isDue(WORKSPACE, CONNECTION, renewal)).isTrue();

        renewer.check(WORKSPACE, renewal);

        assertThat(renewer.isDue(WORKSPACE, CONNECTION, renewal)).isFalse();
        connection.setCredentials(new BearerToken("glpat-new", null), mock(CredentialBundleConverter.class));
        assertThat(renewer.isDue(WORKSPACE, CONNECTION, renewal)).isTrue();
    }

    @Test
    void shouldAskAboutARefusedTokenEachTimeUntilTheProviderAcceptsIt() {
        connection = connection(new TokenMetadata(null, NOW, null));
        ConnectionFixtures.report(connection, ConnectionProblemType.CREDENTIAL_REFUSED, NOW);
        when(renewal.look(any())).thenReturn(new NoAnswer(true, 401)).thenReturn(new Look.Accepted(null, null));
        var renewer = renewer(7);

        renewer.check(WORKSPACE, renewal);
        assertThat(renewer.isDue(WORKSPACE, CONNECTION, renewal)).isTrue();
        renewer.check(WORKSPACE, renewal);

        verify(problems).observeCredential(WORKSPACE, connection.fencingToken(), NOW, false);
    }

    private Connection connection(@Nullable TokenMetadata metadata) {
        Connection created = new Connection(
                WORKSPACE, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, metadata));
        ReflectionTestUtils.setField(created, "id", CONNECTION);
        ConnectionFixtures.reachState(created, ConnectionState.ACTIVE);
        lenient()
                .when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(created));
        lenient().when(connections.findInWorkspace(WORKSPACE, CONNECTION)).thenReturn(Optional.of(created));
        lenient()
                .when(connections.findAccessToken(WORKSPACE, CONNECTION))
                .thenReturn(Optional.of(new BearerToken(TOKEN, null)));
        return created;
    }

    private TokenRenewer renewer(int daysBefore) {
        return renewer(daysBefore, ClusterLocks.free());
    }

    private TokenRenewer renewer(int daysBefore, ClusterLock locks) {
        lenient().when(renewal.rule()).thenReturn(new TokenRenewal.Rule(daysBefore, 90, LONGEST_RENEWAL));
        var renewer = new TokenRenewer(
                connections,
                replaceToken,
                changeLogWriter,
                problems,
                sharedTokens,
                Clock.fixed(NOW, ZoneOffset.UTC),
                locks,
                silentMode,
                changesWhen(() -> true),
                mock(PlatformTransactionManager.class));
        ReflectionTestUtils.setField(renewer, "entityManager", mock(EntityManager.class));
        return renewer;
    }
}
