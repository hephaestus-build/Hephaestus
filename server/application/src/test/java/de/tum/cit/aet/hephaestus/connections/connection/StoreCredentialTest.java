package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.TokenMetadata;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAudit;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

class StoreCredentialTest extends BaseUnitTest {

    private static final BearerToken TOKEN = new BearerToken("glpat-new", null);
    private static final Cause BY_AN_ADMIN = Cause.credentialReplaced(11L, 42L);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final ConnectionAuditRepository history = mock(ConnectionAuditRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final CredentialBundleConverter converter =
            new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
    private final StoreCredential credentials = new StoreCredential(connections, history, converter, events);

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
                .containsExactly("CREDENTIAL_REPLACED", ConnectionState.ACTIVE, ConnectionState.ACTIVE, 42L);
        verify(events).publishEvent(new ConnectionCredentialsReplacedEvent(11L, 7L, IntegrationKind.GITLAB));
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
                .withTokenMetadata(new TokenMetadata(LocalDate.EPOCH, Instant.EPOCH)));

        credentials.store(connection, TOKEN, BY_AN_ADMIN);

        assertThat(((GitLabConfig) connection.getConfig()).tokenMetadata()).isNull();
    }

    @Test
    void shouldTellNobodyWhenTheProviderGivesNoCredential() {
        credentials.store(connection(ConnectionState.ACTIVE), null, BY_AN_ADMIN);

        verifyNoInteractions(history, events);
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

    private static Connection connection(ConnectionState state) {
        var connection = new Connection(7L, IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.com", 42L, null));
        ConnectionFixtures.reachState(connection, state);
        ReflectionTestUtils.setField(connection, "id", 11L);
        return connection;
    }
}
