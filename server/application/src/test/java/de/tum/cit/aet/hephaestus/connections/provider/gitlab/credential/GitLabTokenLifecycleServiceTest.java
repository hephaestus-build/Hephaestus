package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionChangeLogWriter;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient.TokenInfo;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookProperties;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.springframework.http.HttpHeaders;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** What one daily check decides. The integration test proves the locks, the transactions and the stored rows. */
@Tag("unit")
class GitLabTokenLifecycleServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 1L;
    private static final long CONNECTION = 5L;
    private static final Instant NOW = Instant.parse("2026-12-22T03:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);
    private static final String TOKEN = "glpat-stored";

    @Mock
    private ConnectionService connections;

    @Mock
    private ReplaceToken replaceToken;

    @Mock
    private ConnectionChangeLogWriter changeLogWriter;

    @Mock
    private GitLabTokenRotationClient rotation;

    @Mock
    private GitLabCredentialHealth health;

    @Mock
    private SilentModeQuery silentMode;

    @Mock
    private SharedTokens sharedTokens;

    private Connection connection;

    @BeforeEach
    void connect() {
        connection = connection(null);
    }

    @Test
    void shouldAskGitLabNothingWhenTheWorkspaceHasNoActiveConnection() {
        when(connections.findActive(WORKSPACE, IntegrationKind.GITLAB)).thenReturn(Optional.empty());

        service(7).check(WORKSPACE);

        verifyNoInteractions(rotation, health);
    }

    @Test
    void shouldAskGitLabNothingWhenTheConnectionHasNoToken() {
        when(connections.findBearerToken(WORKSPACE, CONNECTION)).thenReturn(Optional.empty());

        service(7).check(WORKSPACE);

        verifyNoInteractions(rotation, health);
    }

    @Test
    void shouldAskGitLabNothingWhileAnotherServerChecksTheToken() {
        service(7, ClusterLocks.held()).check(WORKSPACE);

        verifyNoInteractions(rotation, health);
    }

    @Test
    void shouldStoreThatATokenNeverExpires() {
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, null));

        service(7).check(WORKSPACE);

        assertThat(((GitLabConfig) connection.getConfig()).tokenMetadata()).isEqualTo(new TokenMetadata(null, NOW));
        verify(health).observe(WORKSPACE, TOKEN, false);
        verify(health).expiring(WORKSPACE, false);
        verify(rotation, never()).rotateToken(any(), any());
    }

    @Test
    void shouldOnlyReportAnExpiringTokenWhenRotationIsOff() {
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, TODAY));

        service(0).check(WORKSPACE);

        verify(health).expiring(WORKSPACE, true);
        verify(rotation, never()).rotateToken(any(), any());
    }

    @Test
    void shouldNotReportATokenThatExpiresAfterTheThreshold() {
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, TODAY.plusDays(8)));

        service(7).check(WORKSPACE);

        verify(health).expiring(WORKSPACE, false);
        verify(rotation, never()).rotateToken(any(), any());
    }

    @Test
    void shouldReportARefusedTokenAsRefusedAlsoWhenItWasExpiring() {
        connection = connection(new TokenMetadata(TODAY, NOW));
        when(rotation.probe(any()))
                .thenThrow(
                        WebClientResponseException.create(401, "Unauthorized", HttpHeaders.EMPTY, new byte[0], null));

        service(7).check(WORKSPACE);

        verify(health).observe(WORKSPACE, TOKEN, true);
        verify(health, never()).expiring(anyLong(), anyBoolean());
    }

    @Test
    void shouldReportNothingAboutTheTokenWhenGitLabFails() {
        when(rotation.probe(any()))
                .thenThrow(WebClientResponseException.create(503, "Unavailable", HttpHeaders.EMPTY, new byte[0], null));

        service(7).check(WORKSPACE);

        verifyNoInteractions(health);
    }

    @Test
    void shouldReportNothingAboutTheTokenDuringALimit() {
        when(rotation.probe(any())).thenThrow(new ProviderReply.ThrottleException(NOW));

        service(7).check(WORKSPACE);

        verifyNoInteractions(health);
    }

    @Test
    void shouldReportNoUncertainRotationWhenALimitHeldIt() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, TODAY));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(Set.of(CONNECTION));
        when(rotation.rotateToken(any(), any())).thenThrow(new ProviderReply.ThrottleException(NOW));

        service(7).check(WORKSPACE);

        verify(health).expiring(WORKSPACE, true);
        verify(changeLogWriter, never()).recordSystemEvent(anyLong(), anyLong(), any(), any());
    }

    @Test
    void shouldNotRenewATokenThatAnotherWorkspaceHoldsToo() {
        ConnectionFixtures.nameToken(connection, TOKEN);
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, TODAY));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenAnswer(comparison -> {
            ConnectionFixtures.report(connection, ConnectionProblemType.CREDENTIAL_SHARED, NOW);
            return Set.of(CONNECTION);
        });

        service(7).check(WORKSPACE);

        verify(rotation, never()).rotateToken(any(), any());
        verify(health).expiring(WORKSPACE, true);
    }

    /** Another connection could hold the same token, and nobody would know. */
    @ParameterizedTest
    @CsvSource({"false, true", "true, false"})
    void shouldNotRenewATokenThatWasNotCompared(boolean compared, boolean named) {
        if (named) ConnectionFixtures.nameToken(connection, TOKEN);
        when(rotation.probe(any())).thenReturn(new TokenInfo(1L, 2L, TODAY));
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenReturn(compared ? Set.of(CONNECTION) : Set.of());

        service(7).check(WORKSPACE);

        verify(rotation, never()).rotateToken(any(), any());
        verify(health).expiring(WORKSPACE, true);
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
                .when(connections.findBearerToken(WORKSPACE, CONNECTION))
                .thenReturn(Optional.of(new BearerToken(TOKEN, null)));
        return created;
    }

    private GitLabTokenLifecycleService service(int thresholdDays) {
        return service(thresholdDays, ClusterLocks.free());
    }

    private GitLabTokenLifecycleService service(int thresholdDays, ClusterLock locks) {
        var service = new GitLabTokenLifecycleService(
                connections,
                replaceToken,
                changeLogWriter,
                rotation,
                health,
                sharedTokens,
                new WebhookProperties(
                        null,
                        null,
                        null,
                        new WebhookProperties.TokenRotation(thresholdDays, 90),
                        new WebhookProperties.Http(26_214_400L),
                        new WebhookProperties.Routing(null, null)),
                Clock.fixed(NOW, ZoneOffset.UTC),
                locks,
                silentMode,
                () -> true,
                mock(PlatformTransactionManager.class));
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
        return service;
    }
}
