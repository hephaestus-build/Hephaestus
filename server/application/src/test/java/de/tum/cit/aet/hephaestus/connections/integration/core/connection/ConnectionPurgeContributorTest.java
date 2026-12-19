package de.tum.cit.aet.hephaestus.connections.integration.core.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.CredentialReaders;
import de.tum.cit.aet.hephaestus.testconfig.RecordingPrivacyJournal;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.lang.reflect.Field;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationEventPublisher;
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
    private ActiveSyncJobFence activeSyncJobs;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private ConnectionStrategy connectionStrategy;

    private final RecordingPrivacyJournal journal = new RecordingPrivacyJournal();
    private CredentialBundleConverter credentialConverter;
    private ConnectionService connectionService;
    private final ProviderResourceRepairs resourceRepairs = mock(ProviderResourceRepairs.class);
    private final ProviderResourceRegistrations resourceRegistrations = mock(ProviderResourceRegistrations.class);
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        credentialConverter = new CredentialBundleConverter("a".repeat(32));
        connectionService = new ConnectionService(
                connectionRepository,
                auditRepository,
                credentialConverter,
                eventPublisher,
                activeSyncJobs,
                CredentialReaders.forTests(credentialConverter),
                mock(SourceProviderNamespaces.class),
                Clock.systemUTC(),
                resourceRepairs,
                resourceRegistrations,
                new ActiveScmConnections(connectionRepository, mock(CredentialReader.class)),
                journal);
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
    void purge_recordsRemovalBeforeScrubbingCredentialsWithoutConsultingTheSyncFence() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, IntegrationState.SUSPENDED);
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        AtomicBoolean tornDownWithCredentials = new AtomicBoolean();
        doAnswer(invocation -> {
                    tornDownWithCredentials.set(connection.getCredentialsEncrypted() != null);
                    return null;
                })
                .when(resourceRegistrations)
                .requestRemoval(eq(connection), eq(false));

        contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID);

        assertThat(tornDownWithCredentials).isTrue();
        verify(connectionStrategy).eraseLocalDataForPurge(erasureRef(connection));
        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        verify(activeSyncJobs, never()).requestCancelForTeardown(anyLong());
        assertThat(journal.facts())
                .containsExactly(new RecordingPrivacyJournal.Fact(
                        PrivacyJournalKind.CONNECTION_ERASED,
                        Map.of("workspaceId", WORKSPACE_ID, "connectionId", 55L)));
    }

    @Test
    void purge_preservesCredentialsWhenRemovalIntentCannotBeRecorded() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));
        doThrow(new IllegalStateException("cannot record removal intent"))
                .when(resourceRegistrations)
                .requestRemoval(eq(connection), eq(false));
        assertThatThrownBy(() -> contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot record removal intent");

        assertThat(connection.getState()).isEqualTo(IntegrationState.ACTIVE);
        assertThat(connection.getCredentialsEncrypted()).isNotNull();
        verify(connectionStrategy, never()).eraseLocalDataForPurge(any());
    }

    @Test
    void purge_scrubsCredentialsWhenDisabledProviderHasNoStrategy() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));

        contributor(List.of()).deleteWorkspaceData(WORKSPACE_ID);

        assertThat(connection.getState()).isEqualTo(IntegrationState.UNINSTALLED);
        assertThat(connection.getCredentialsEncrypted()).isNull();
        // Recovery could not disconnect it again without the strategy; the workspace purge fact covers its data.
        assertThat(journal.facts()).isEmpty();
    }

    @Test
    void purge_skipsAlreadyUninstalledConnections() throws Exception {
        Connection connection = activeConnectionWithCredentials();
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        when(connectionRepository.findByWorkspaceId(WORKSPACE_ID)).thenReturn(List.of(connection));

        contributor(List.of(connectionStrategy)).deleteWorkspaceData(WORKSPACE_ID);

        verify(auditRepository, never()).save(any());
        verify(connectionStrategy, never()).eraseLocalDataForPurge(any());
    }

    private ConnectionPurgeContributor contributor(List<ConnectionStrategy> strategies) {
        return new ConnectionPurgeContributor(
                connectionRepository,
                auditRepository,
                connectionService,
                new StaticListableBeanFactory().getBeanProvider(ProviderTeardown.class),
                strategies);
    }

    private static IntegrationRef erasureRef(Connection connection) {
        return new IntegrationRef(
                connection.getKind(),
                connection.getWorkspace().getId(),
                connection.getInstanceKey(),
                connection.getId());
    }

    private Connection activeConnectionWithCredentials() throws Exception {
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, null, null, Set.of()));
        Field id = Connection.class.getDeclaredField("id");
        id.setAccessible(true);
        id.set(connection, 55L);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connection.setCredentials(new BearerToken("ghp-secret", null), credentialConverter);
        lenient()
                .when(connectionRepository.findByIdAndWorkspaceId(55L, WORKSPACE_ID))
                .thenReturn(Optional.of(connection));
        return connection;
    }
}
