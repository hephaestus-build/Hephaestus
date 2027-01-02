package de.tum.cit.aet.hephaestus.context.connections.connection;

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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.audit.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private static final Set<IntegrationKind> KINDS = Set.of(IntegrationKind.GITHUB);

    @Mock
    private ConnectionRepository connectionRepository;

    @Mock
    private ConnectionAuditRepository auditRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private PlatformTransactionManager transactionManager;

    private final ConnectionErasures erasures = mock(ConnectionErasures.class);
    private CredentialBundleConverter credentialConverter;
    private ConnectionLifecycle connectionLifecycle;
    private final IntegrationCatalog tools = mock(IntegrationCatalog.class);
    private final StaticListableBeanFactory teardowns = new StaticListableBeanFactory();
    private final ProviderResourceAdoption adoption = mock(ProviderResourceAdoption.class);
    private final ProviderResourceRegistrations resourceRegistrations = mock(ProviderResourceRegistrations.class);
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        connectionLifecycle = new ConnectionLifecycle(
                connectionRepository,
                new ConnectionChangeLogWriter(connectionRepository, auditRepository),
                credentialConverter,
                eventPublisher,
                mock(SourceProviderNamespaces.class),
                Clock.systemUTC(),
                mock(ConnectionResources.class),
                adoption,
                resourceRegistrations,
                erasures,
                tools,
                mock(MemberConnections.class),
                mock(OwnerScope.class));
        lenient().when(connectionRepository.save(any(Connection.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(tools.readableKinds()).thenReturn(KINDS);
        workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        lenient()
                .when(connectionRepository.findLifecycleVersion(anyLong(), anyLong()))
                .thenReturn(Optional.of(0L));
    }

    @Test
    void purge_recordsRemovalBeforeScrubbingCredentials() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceIdAndKindIn(WORKSPACE_ID, KINDS))
                .thenReturn(List.of(connection));
        AtomicBoolean tornDownWithCredentials = new AtomicBoolean();
        doAnswer(invocation -> {
                    tornDownWithCredentials.set(connection.getCredentialsEncrypted() != null);
                    return null;
                })
                .when(resourceRegistrations)
                .requestRemoval(connection);

        contributor().deleteWorkspaceData(WORKSPACE_ID);

        assertThat(tornDownWithCredentials).isTrue();
        verify(erasures).erase(erasureRef(connection));
        assertThat(connection.getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
    }

    @Test
    void purge_preservesCredentialsWhenRemovalIntentCannotBeRecorded() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceIdAndKindIn(WORKSPACE_ID, KINDS))
                .thenReturn(List.of(connection));
        doThrow(new IllegalStateException("cannot record removal intent"))
                .when(resourceRegistrations)
                .requestRemoval(connection);
        assertThatThrownBy(() -> contributor().deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot record removal intent");

        assertThat(connection.getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        verify(erasures, never()).erase(any());
    }

    @Test
    void purge_skipsAlreadyUninstalledConnections() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        when(connectionRepository.findByWorkspaceIdAndKindIn(WORKSPACE_ID, KINDS))
                .thenReturn(List.of(connection));

        contributor().deleteWorkspaceData(WORKSPACE_ID);

        verify(auditRepository, never()).save(any());
        verify(erasures, never()).erase(any());
    }

    @Test
    void shouldAskToTryAgainWhenTheDatabaseFailsDuringAPendingRemoval() throws Exception {
        pendingRemoval(new CannotAcquireLockException("lock timeout"));

        assertThatThrownBy(() -> contributor().deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(WorkspacePurgeBlockedException.class)
                .hasMessage(
                        "Hephaestus could not record the pending GitHub removal, so it did not remove the workspace."
                                + " Try again when the database is available.");
    }

    @Test
    void shouldNotBlameTheDatabaseForAFaultOfOurs() throws Exception {
        var fault = new IllegalStateException("a fault in the code");
        pendingRemoval(fault);

        assertThatThrownBy(() -> contributor().deleteWorkspaceData(WORKSPACE_ID))
                .isSameAs(fault);
    }

    @Test
    void shouldStopThePurgeInARoleThatCannotRemoveAtTheProvider() throws Exception {
        pendingRemoval(null);

        assertThatThrownBy(() -> contributor().deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(NoSuchBeanDefinitionException.class);
        verify(auditRepository, never()).deleteAllByWorkspaceId(anyLong());
    }

    /** A disconnected connection that keeps its credential, and a removal that fails with {@code fault}. */
    private void pendingRemoval(@Nullable RuntimeException fault) throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection.requestProviderResourceCleanup(Instant.EPOCH);
        when(connectionRepository.findByWorkspaceIdAndKindIn(WORKSPACE_ID, KINDS))
                .thenReturn(List.of(connection));
        if (fault == null) return;
        var removal = mock(ConnectionProviderResourceCleanup.class);
        doThrow(fault).when(removal).removeForErasure(connection);
        teardowns.addBean("providerResourceCleanup", removal);
    }

    @Test
    void purge_erasesTheDataOfARemovedConnectionAndLeavesNoDate() throws Exception {
        Connection connection = removedConnection();

        contributor().deleteWorkspaceData(WORKSPACE_ID);

        verify(erasures).erase(erasureRef(connection));
        assertThat(connection.getEraseAfter()).isNull();
    }

    @Test
    void shouldKeepTheErasureDateWhenAnOwnerIsMissing() throws Exception {
        Connection connection = removedConnection();
        var due = connection.getEraseAfter();
        doThrow(new IllegalStateException("Missing source owner"))
                .when(erasures)
                .erase(erasureRef(connection));
        assertThatThrownBy(() -> contributor().deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Missing source owner");
        assertThat(connection.getEraseAfter()).isEqualTo(due);
        verify(auditRepository, never()).deleteAllByWorkspaceId(WORKSPACE_ID);
    }

    private Connection removedConnection() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection.keepDataUntil(Instant.parse("2026-11-10T12:00:00Z"));
        when(connectionRepository.findByWorkspaceIdAndKindIn(WORKSPACE_ID, KINDS))
                .thenReturn(List.of(connection));
        return connection;
    }

    private ConnectionPurgeContributor contributor() {
        return new ConnectionPurgeContributor(
                connectionRepository,
                auditRepository,
                connectionLifecycle,
                erasures,
                teardowns.getBeanProvider(ConnectionProviderResourceCleanup.class),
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
