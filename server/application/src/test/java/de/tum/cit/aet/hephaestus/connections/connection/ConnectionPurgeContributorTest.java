package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.removal.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.connections.removal.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeBlockedException;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class ConnectionPurgeContributorTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionAuditRepository auditRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private ConnectionStrategy connectionStrategy;

    private final ConnectionErasures erasures = mock(ConnectionErasures.class);
    private CredentialBundleConverter credentialConverter;
    private ConnectionLifecycle connectionLifecycle;
    private final IntegrationCatalog.Registered tools = mock(IntegrationCatalog.Registered.class);
    private final StaticListableBeanFactory teardowns = new StaticListableBeanFactory();
    private final ProviderResourceOperations resourceOperations = mock(ProviderResourceOperations.class);
    private final ProviderResourceRegistrations resourceRegistrations = mock(ProviderResourceRegistrations.class);
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        connectionLifecycle = new ConnectionLifecycle(
                connectionRepository,
                auditRepository,
                credentialConverter,
                eventPublisher,
                mock(SourceProviderNamespaces.class),
                Clock.systemUTC(),
                mock(ConnectionResources.class),
                resourceOperations,
                resourceRegistrations,
                erasures,
                tools);
        lenient().when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(connectionStrategy.kind()).thenReturn(IntegrationKind.GITHUB);
        workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        lenient()
                .when(connectionRepository.findLifecycleVersion(anyLong(), anyLong()))
                .thenReturn(Optional.of(0L));
    }

    @Test
    void purge_recordsRemovalBeforeScrubbingCredentials() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        AtomicBoolean tornDownWithCredentials = new AtomicBoolean();
        doAnswer(invocation -> {
                    tornDownWithCredentials.set(connection.getCredentialsEncrypted() != null);
                    return null;
                })
                .when(resourceRegistrations)
                .requestRemoval(connection);

        contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID);

        assertThat(tornDownWithCredentials).isTrue();
        verify(erasures).erase(erasureRef(connection));
        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
    }

    @Test
    void purge_preservesCredentialsWhenRemovalIntentCannotBeRecorded() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        doThrow(new IllegalStateException("cannot record removal intent"))
                .when(resourceRegistrations)
                .requestRemoval(connection);
        assertThatThrownBy(() -> contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot record removal intent");

        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        verify(erasures, never()).erase(any());
    }

    @Test
    void purge_scrubsCredentialsWhenDisabledProviderHasNoStrategy() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));

        contributor(List.of()).deleteWorkspaceData(WORKSPACE_ID);

        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        // Recovery could not disconnect it again without the strategy; the workspace purge fact covers its data.
        verify(erasures, never()).erase(any());
    }

    @Test
    void purge_skipsAlreadyUninstalledConnections() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));

        contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID);

        verify(auditRepository, never()).save(any());
        verify(erasures, never()).erase(any());
    }

    @Test
    void shouldAskToTryAgainWhenTheDatabaseFailsDuringAPendingRemoval() throws Exception {
        pendingRemoval(new CannotAcquireLockException("lock timeout"));
        when(tools.displayName(IntegrationKind.GITHUB)).thenReturn("GitHub");

        assertThatThrownBy(() -> contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(WorkspacePurgeBlockedException.class)
                .hasMessage(
                        "Hephaestus could not record the pending GitHub removal, so it did not remove the workspace."
                                + " Try again when the database is available.");
    }

    @Test
    void shouldNotBlameTheDatabaseForAFaultOfOurs() throws Exception {
        var fault = new IllegalStateException("a fault in the code");
        pendingRemoval(fault);

        assertThatThrownBy(() -> contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID))
                .isSameAs(fault);
    }

    @Test
    void shouldStopThePurgeInARoleThatCannotRemoveAtTheProvider() throws Exception {
        pendingRemoval(null);

        assertThatThrownBy(() -> contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
        verify(auditRepository, never()).deleteAllByWorkspaceId(anyLong());
    }

    /** A disconnected connection that keeps its credential, and a removal that fails with {@code fault}. */
    private void pendingRemoval(@Nullable RuntimeException fault) throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection.requestProviderRemoval(Instant.EPOCH);
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        if (fault == null) return;
        var removal = mock(ConnectionProviderRemoval.class);
        doThrow(fault).when(removal).removeForErasure(connection);
        teardowns.addBean("providerRemoval", removal);
    }

    @Test
    void purge_erasesTheDataOfARemovedConnectionAndLeavesNoDate() throws Exception {
        Connection connection = removedConnection();

        contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID);

        verify(erasures).erase(erasureRef(connection));
        assertThat(connection.getEraseAfter()).isNull();
    }

    @Test
    void purge_leavesNoDateWhenTheProviderOfARemovedConnectionIsTurnedOff() throws Exception {
        Connection connection = removedConnection();

        contributor(List.of()).deleteWorkspaceData(WORKSPACE_ID);

        assertThat(connection.getEraseAfter()).isNull();
        verify(erasures, never()).erase(any());
    }

    private Connection removedConnection() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection.keepDataUntil(Instant.parse("2026-11-10T12:00:00Z"));
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        return connection;
    }

    private ConnectionPurgeContributor contributor(List<ConnectionStrategy> strategies) {
        return new ConnectionPurgeContributor(
                connectionRepository,
                auditRepository,
                connectionLifecycle,
                erasures,
                teardowns.getBeanProvider(ConnectionProviderRemoval.class),
                new ConnectionStrategies(strategies),
                tools);
    }

    private static WorkspaceConnectionRef erasureRef(Connection connection) {
        return new WorkspaceConnectionRef(
                connection.getKind(),
                connection.getWorkspaceId(),
                connection.getProviderAccountId(),
                connection.getId());
    }

    private Connection activeConnectionWithCredentials() throws Exception {
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(100L, null));
        Field id = Connection.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(connection, 55L);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(55L, WORKSPACE_ID))
                .thenReturn(Optional.of(connection));
        return connection;
    }
}
