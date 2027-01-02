package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionsOfOrganizationFixture.organization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

class StoreCredentialTest extends BaseUnitTest {

    private static final BearerToken TOKEN = new BearerToken("glpat-new", null);
    private static final Cause BY_AN_ADMIN = Cause.credentialReplaced(11L, 42L);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final ConnectionAuditRepository history = mock(ConnectionAuditRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final CredentialBundleConverter converter =
            new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
    private final StoreCredential credentials = new StoreCredential(
            connections,
            organization(connections),
            new ConnectionChangeLogWriter(connections, history),
            converter,
            CredentialReaders.forTests(converter),
            events);

    @BeforeEach
    void setUp() {
        when(connections.saveAndFlush(any(Connection.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void shouldNameThePersonAndTellTheOthersWhenAnActiveConnectionGetsANewCredential() {
        var connection = connection(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-old", null), converter);

        credentials.store(connection, TOKEN, BY_AN_ADMIN);

        var entry = ArgumentCaptor.forClass(ConnectionAudit.class);
        verify(history).save(entry.capture());
        assertThat(entry.getValue())
                .extracting("eventType", "fromState", "toState", "actorAccountId")
                .containsExactly("CREDENTIAL_REPLACED", "ACTIVE", "ACTIVE", 42L);
        verify(events)
                .publishEvent(new ConnectionCredentialsReplacedEvent(11L, 7L, IntegrationKind.GITLAB, null, null));
        verify(events).publishEvent(connection.accessRestored(false, null));
    }

    @ParameterizedTest
    @EnumSource(names = {"CREDENTIAL_REFUSED", "CREDENTIAL_UNREADABLE"})
    void shouldNameTheProblemOfTheOldCredentialWhenItStoppedTheSync(ConnectionProblemType problem) {
        var connection = connection(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-old", null), converter);
        if (problem == ConnectionProblemType.CREDENTIAL_UNREADABLE)
            ReflectionTestUtils.setField(connection, "credentialsReencryptionFailedAt", Instant.EPOCH);
        else ConnectionFixtures.report(connection, problem, Instant.EPOCH);

        credentials.store(connection, TOKEN, BY_AN_ADMIN);

        verify(events)
                .publishEvent(new ConnectionCredentialsReplacedEvent(
                        11L, 7L, IntegrationKind.GITLAB, problem, Instant.EPOCH));
        verify(events).publishEvent(connection.accessRestored(false, null));
    }

    /** A renewal of a working token, a first token and the token of a connect start no sync of their own. */
    @Test
    void shouldNameNoProblemWhenNoSyncWasStopped() {
        var working = connection(ConnectionState.ACTIVE);
        working.setCredentials(new BearerToken("glpat-old", null), converter);
        ConnectionFixtures.report(working, ConnectionProblemType.CREDENTIAL_EXPIRING, Instant.EPOCH);
        var ended = connection(ConnectionState.ACTIVE);
        ConnectionFixtures.report(ended, ConnectionProblemType.CREDENTIAL_REFUSED, Instant.EPOCH);
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);

        credentials.store(working, TOKEN, BY_AN_ADMIN);
        credentials.store(connection(ConnectionState.ACTIVE), TOKEN, BY_AN_ADMIN);
        credentials.store(ended, TOKEN, BY_AN_ADMIN);

        verify(events, times(3))
                .publishEvent(new ConnectionCredentialsReplacedEvent(11L, 7L, IntegrationKind.GITLAB, null, null));
    }

    /** The registry can still hold an event of the last release, which named no problem. */
    @Test
    void shouldReadAnEventThatTheLastReleaseStored() {
        assertThat(JsonMapper.shared()
                        .readValue(
                                "{\"connectionId\":11,\"workspaceId\":7,\"kind\":\"GITLAB\"}",
                                ConnectionCredentialsReplacedEvent.class))
                .isEqualTo(new ConnectionCredentialsReplacedEvent(11L, 7L, IntegrationKind.GITLAB, null, null));
    }

    @Test
    void shouldAddNoEntryForTheFirstCredential() {
        credentials.store(connection(ConnectionState.ACTIVE), TOKEN, BY_AN_ADMIN);
        credentials.store(connection(ConnectionState.DISCONNECTED), TOKEN, BY_AN_ADMIN);

        verifyNoInteractions(history);
    }

    @Test
    void shouldForgetWhenTheOldTokenExpires() {
        var connection = connection(ConnectionState.ACTIVE);
        connection.setConfig(((GitLabConfig) connection.getConfig())
                .withTokenMetadata(new TokenMetadata(LocalDate.EPOCH, Instant.EPOCH, null)));

        credentials.store(connection, TOKEN, BY_AN_ADMIN);

        assertThat(((GitLabConfig) connection.getConfig()).tokenMetadata()).isNull();
    }

    @Test
    void shouldTellOnlyOfTheNewAccessWhenTheProviderGivesNoCredentialAndNothingStopsTheSync() {
        var connection = connection(ConnectionState.ACTIVE);
        var stopped = connection(ConnectionState.ACTIVE);
        ConnectionFixtures.report(stopped, ConnectionProblemType.PROVIDER_SUSPENDED, Instant.EPOCH);

        credentials.store(connection, null, BY_AN_ADMIN);
        credentials.store(stopped, null, BY_AN_ADMIN);
        credentials.store(connection(ConnectionState.DISCONNECTED), null, BY_AN_ADMIN);

        verify(events).publishEvent(connection.accessRestored(false, null));
        verifyNoMoreInteractions(events);
        verifyNoInteractions(history);
    }

    @Test
    void shouldAddNoEntryAndTellNobodyWhenTheConnectionChangedAfterItWasRead() {
        var connection = connection(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-old", null), converter);
        when(connections.saveAndFlush(connection))
                .thenThrow(new ObjectOptimisticLockingFailureException(Connection.class, 11L));

        assertThatThrownBy(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        verifyNoInteractions(history, events);
    }

    @Test
    void shouldRefuseATokenThatAnotherConnectionHoldsAndKeepTheStoredOne() {
        var connection = connection(ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("glpat-old", null), converter);
        activeAre(connection, holder(12L, "https://gitlab.com", "glpat-new"));

        // GitLab ignores the spaces, so they make no other token.
        assertThatThrownBy(() -> credentials.store(connection, new BearerToken(" glpat-new\n", null), BY_AN_ADMIN))
                .isInstanceOf(TokenInUseException.class)
                .hasMessage(
                        "Another connection already uses this token. Create a separate token for this connection, then"
                                + " enter that one.");

        assertThat(connection.credentials(converter)).contains(new BearerToken("glpat-old", null));
        assertThat(connection.getTokenDigest()).isEqualTo(TokenDigest.of("glpat-old"));
        verify(connections, never()).saveAndFlush(any(Connection.class));
        verifyNoInteractions(history, events);
    }

    /** After an upgrade, no digest names the stored tokens until the first comparison. */
    @Test
    void shouldRefuseATokenThatNothingNamedYet() {
        var connection = connection(ConnectionState.ACTIVE);
        var holder = holder(12L, "https://gitlab.com", "glpat-new");
        ConnectionFixtures.forgetToken(holder);
        activeAre(holder);

        assertThatThrownBy(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN))
                .isInstanceOf(TokenInUseException.class);
    }

    @Test
    void shouldStoreATokenThatOnlyThisConnectionOrAnotherServerHolds() {
        var connection = holder(11L, "https://gitlab.com", "glpat-new");
        activeAre(connection, holder(12L, "https://gitlab.example.org", "glpat-new"));

        assertThatCode(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN)).doesNotThrowAnyException();
    }

    @Test
    void shouldStillFindTheHolderWhenAnotherStoredTokenCannotBeRead() {
        var connection = connection(ConnectionState.ACTIVE);
        var broken = holder(12L, "https://gitlab.com", "glpat-broken");
        ReflectionTestUtils.setField(broken, "credentialsEncrypted", new byte[] {1});
        activeAre(broken, holder(13L, "https://gitlab.com", "used"));

        assertThatThrownBy(() -> credentials.store(connection, new BearerToken("used", null), BY_AN_ADMIN))
                .isInstanceOf(TokenInUseException.class);
        assertThatCode(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN)).doesNotThrowAnyException();
    }

    /** The event ends the report that kept this connection out of the index, so the index answers only after it. */
    @Test
    void shouldRefuseATokenThatAnotherConnectionTookWhileThisOneReportedASharedToken() {
        var connection = connection(ConnectionState.ACTIVE);
        doThrow(refusedBy("uq_connection_one_active_holder_per_token"))
                .when(connections)
                .flush();

        assertThatThrownBy(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN))
                .isInstanceOf(TokenInUseException.class);
    }

    @Test
    void shouldRefuseATokenThatAnotherConnectionTookAtTheSameMoment() {
        var connection = connection(ConnectionState.ACTIVE);
        when(connections.saveAndFlush(connection)).thenThrow(refusedBy("uq_connection_one_active_holder_per_token"));

        assertThatThrownBy(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN))
                .isInstanceOf(TokenInUseException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);

        verifyNoInteractions(history, events);
    }

    @Test
    void shouldNotCallAnotherRefusalOfTheDatabaseASharedToken() {
        var connection = connection(ConnectionState.ACTIVE);
        when(connections.saveAndFlush(connection)).thenThrow(refusedBy("uq_any"));

        assertThatThrownBy(() -> credentials.store(connection, TOKEN, BY_AN_ADMIN))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** The digest changes with the credential, so it never names a token that the connection no longer stores. */
    @Test
    void shouldNameTheTokenOnlyWhileTheConnectionStoresIt() {
        var connection = connection(ConnectionState.ACTIVE);
        credentials.store(connection, TOKEN, BY_AN_ADMIN);
        assertThat(connection.getTokenDigest()).isEqualTo(TokenDigest.of("glpat-new"));

        credentials.store(connection, null, BY_AN_ADMIN);

        assertThat(connection.getTokenDigest()).isNull();
    }

    /** Hephaestus renews no Outline key, so one key can serve two workspaces. */
    @Test
    void shouldNotCompareATokenThatHephaestusDoesNotRenew() {
        var connection =
                new Connection(7L, IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", "team"));
        ReflectionTestUtils.setField(connection, "id", 11L);
        ReflectionTestUtils.setField(connection, "updatedAt", Instant.EPOCH);

        credentials.store(connection, new BearerToken("ol_api_key", null), BY_AN_ADMIN);

        assertThat(connection.getTokenDigest()).isNull();
        verify(connections, never()).findStoredTokens(anyLong(), any());
    }

    private static DataIntegrityViolationException refusedBy(String constraint) {
        return new DataIntegrityViolationException(
                "duplicate key",
                new ConstraintViolationException("duplicate key", new SQLException("duplicate key"), constraint));
    }

    private void activeAre(Connection... active) {
        when(connections.findWorkspaceIds("GITLAB"))
                .thenReturn(Stream.of(active).map(Connection::getWorkspaceId).toList());
        when(connections.findStoredTokens(anyLong(), eq("GITLAB")))
                .thenAnswer(call -> Stream.of(active)
                        .filter(connection -> connection.getWorkspaceId() == call.<Long>getArgument(0))
                        .map(ConnectionFixtures::storedToken)
                        .toList());
    }

    private Connection holder(long id, String server, String token) {
        var connection = new Connection(id, IntegrationKind.GITLAB, new GitLabConfig(server, 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(token, null), converter);
        ReflectionTestUtils.setField(connection, "id", id);
        return connection;
    }

    private static Connection connection(ConnectionState state) {
        var connection = new Connection(7L, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
        ConnectionFixtures.reachState(connection, state);
        ReflectionTestUtils.setField(connection, "id", 11L);
        ReflectionTestUtils.setField(connection, "updatedAt", Instant.EPOCH);
        return connection;
    }
}
