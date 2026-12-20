package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.LlmConnectionPlatform;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceLlmConnectionServiceTest extends BaseUnitTest {

    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets("0123456789abcdef0123456789abcdef");

    @Mock
    private WorkspaceLlmConnectionRepository connectionRepository;

    @Mock
    private WorkspaceLlmModelRepository modelRepository;

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private EgressPolicy egressPolicy;

    @Mock
    private InstanceLlmSettingsService instanceLlmSettingsService;

    @Mock
    private LlmModelLimitDiscovery limitDiscovery;

    @Mock
    private ConfigAuditPort configAudit;

    @Mock
    private EntityManager entityManager;

    @Mock
    private TransactionTemplate transactions;

    private WorkspaceLlmConnectionService connectionService;

    private WorkspaceContext workspaceContext;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        workspace = new Workspace();
        workspace.setId(1L);
        workspace.setWorkspaceSlug("test-workspace");
        connectionService = new WorkspaceLlmConnectionService(
                connectionRepository,
                modelRepository,
                WorkspaceSummaryFixtures.summaries(workspaceRepository),
                egressPolicy,
                instanceLlmSettingsService,
                limitDiscovery,
                configAudit,
                SECRETS,
                transactions);
        lenient()
                .when(transactions.execute(any()))
                .thenAnswer(call ->
                        call.<TransactionCallback<?>>getArgument(0).doInTransaction(mock(TransactionStatus.class)));
        ReflectionTestUtils.setField(connectionService, "entityManager", entityManager);
        lenient().when(entityManager.getReference(Workspace.class, 1L)).thenReturn(workspace);
        workspaceContext =
                new WorkspaceContext(1L, "test-workspace", "Test Workspace", AccountType.ORG, null, Set.of());
    }

    private void byoEnabled(boolean enabled) {
        InstanceLlmSettings settings = new InstanceLlmSettings();
        settings.setAllowWorkspaceConnections(enabled);
        lenient().when(instanceLlmSettingsService.get()).thenReturn(settings);
    }

    private CreateWorkspaceLlmConnectionRequestDTO createRequest() {
        return new CreateWorkspaceLlmConnectionRequestDTO(
                "openai-prod",
                "OpenAI",
                "https://api.openai.com",
                LlmApiProtocol.OPENAI_COMPLETIONS,
                LlmAuthMode.BEARER,
                "sk-abc",
                null,
                null);
    }

    @Nested
    class ByoGate {

        @Test
        void createIsRejectedWhenWorkspaceConnectionsAreDisabled() {
            byoEnabled(false);

            assertThatThrownBy(() -> connectionService.create(workspaceContext, createRequest()))
                    .isInstanceOf(AccessForbiddenException.class);
            verify(connectionRepository, never()).save(any());
        }

        @Test
        void listRemainsAvailableWhenWorkspaceConnectionsAreDisabled() {
            // Viewing must survive an instance admin later disabling the feature, or existing connections
            // become inexplicably invisible to the workspace that owns them.
            when(connectionRepository.findByWorkspaceId(1L)).thenReturn(List.of());

            List<WorkspaceLlmConnection> result = connectionService.list(workspaceContext);

            assertThat(result).isEmpty();
        }
    }

    @Nested
    class Create {

        @Test
        void rejectsDuplicateSlugInTheSameWorkspace() {
            byoEnabled(true);
            when(connectionRepository.findByWorkspaceIdAndSlug(1L, "openai-prod"))
                    .thenReturn(Optional.of(new WorkspaceLlmConnection()));

            assertThatThrownBy(() -> connectionService.create(workspaceContext, createRequest()))
                    .isInstanceOf(LlmConnectionSlugConflictException.class);
            verify(connectionRepository, never()).save(any());
        }

        @Test
        void shouldRefuseABaseUrlTheEgressPolicyRejectsBeforeATransactionOpens() {
            byoEnabled(true);
            doThrow(new IllegalArgumentException("Base URL must be a public https:// address"))
                    .when(egressPolicy)
                    .validate("https://api.openai.com");

            assertThatThrownBy(() -> connectionService.create(workspaceContext, createRequest()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("public https");

            verifyNoInteractions(transactions, connectionRepository, configAudit);
        }

        @Test
        void createdConnectionIsScopedToTheCallingWorkspace() {
            byoEnabled(true);
            when(connectionRepository.findByWorkspaceIdAndSlug(1L, "openai-prod"))
                    .thenReturn(Optional.empty());
            when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));
            when(connectionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            WorkspaceLlmConnection result = connectionService.create(workspaceContext, createRequest());

            assertThat(result.getWorkspace()).isEqualTo(workspace);
            assertThat(result.getSlug()).isEqualTo("openai-prod");
        }

        @Test
        void createdConnectionIsRecordedOnTheWorkspaceConfigAuditTrailWithoutTheApiKey() {
            byoEnabled(true);
            when(connectionRepository.findByWorkspaceIdAndSlug(1L, "openai-prod"))
                    .thenReturn(Optional.empty());
            when(workspaceRepository.findById(1L)).thenReturn(Optional.of(workspace));
            when(connectionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            connectionService.create(workspaceContext, createRequest());

            ArgumentCaptor<ConfigAuditEntry> entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
            verify(configAudit).record(entry.capture());
            assertThat(entry.getValue().entityType()).isEqualTo(ConfigAuditEntityType.WORKSPACE_LLM_CONNECTION);
            assertThat(entry.getValue().workspaceId()).isEqualTo(1L);
            assertThat(entry.getValue().action()).isEqualTo(ConfigAuditAction.CREATED);
            assertThat(entry.getValue().after())
                    .asString()
                    .contains("openai-prod")
                    .doesNotContain("sk-abc");
        }
    }

    @Nested
    class Update {

        @Test
        void declaredConnectionPlatformCanBeChangedAndCleared() {
            WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
            connection.setId(5L);
            connection.setApiProtocol(LlmApiProtocol.OPENAI_RESPONSES);
            when(connectionRepository.findByIdAndWorkspaceIdForUpdate(5L, 1L)).thenReturn(Optional.of(connection));
            when(connectionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            connectionService.update(
                    workspaceContext,
                    5L,
                    new UpdateWorkspaceLlmConnectionRequestDTO(
                            null, null, null, null, LlmConnectionPlatform.AZURE, null));
            assertThat(connection.getConnectionPlatform()).isEqualTo(LlmConnectionPlatform.AZURE);
            assertThat(WorkspaceLlmConnectionDTO.from(connection, SECRETS).connectionPlatform())
                    .isEqualTo(LlmConnectionPlatform.AZURE);

            connectionService.update(
                    workspaceContext,
                    5L,
                    new UpdateWorkspaceLlmConnectionRequestDTO(
                            null, null, null, null, LlmConnectionPlatform.OPENAI, true));
            assertThat(connection.getConnectionPlatform()).isNull();
        }

        @Test
        @DisplayName("a PATCH serializes on the connection row, never a plain tenancy lookup")
        void patchTakesTheLockingRead() {
            // A PATCH writes back every column. Without the lock, a concurrent PATCH that only flips
            // `enabled` reverts this one's key clearing — leaving a credential live that the admin was
            // told was deleted.
            WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
            connection.setId(5L);
            connection.setWorkspace(workspace);
            connection.setSlug("openai-prod");
            connection.replaceApiKey("sk-abc", SECRETS);
            connection.setEnabled(true);
            when(connectionRepository.findByIdAndWorkspaceIdForUpdate(5L, 1L)).thenReturn(Optional.of(connection));
            when(connectionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            WorkspaceLlmConnection result = connectionService.update(
                    workspaceContext,
                    5L,
                    new UpdateWorkspaceLlmConnectionRequestDTO(null, null, true, null, null, null));

            assertThat(result.apiKey(SECRETS)).isNull();
            verify(connectionRepository).findByIdAndWorkspaceIdForUpdate(5L, 1L);
            verify(connectionRepository, never()).findByIdAndWorkspaceId(anyLong(), anyLong());
        }

        @Test
        void throwsNotFoundWhenTheConnectionBelongsToAnotherWorkspace() {
            when(connectionRepository.findByIdAndWorkspaceIdForUpdate(5L, 1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> connectionService.update(
                            workspaceContext,
                            5L,
                            new UpdateWorkspaceLlmConnectionRequestDTO("Renamed", null, null, null, null, null)))
                    .isInstanceOf(EntityNotFoundException.class);
        }
    }

    @Nested
    class Delete {

        @Test
        void rejectsDeleteWhileAWorkspaceModelStillReferencesTheConnection() {
            byoEnabled(true);
            WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
            connection.setId(5L);
            when(connectionRepository.findByIdAndWorkspaceId(5L, 1L)).thenReturn(Optional.of(connection));
            when(modelRepository.existsByConnectionIdAndWorkspaceId(5L, 1L)).thenReturn(true);

            assertThatThrownBy(() -> connectionService.delete(workspaceContext, 5L))
                    .isInstanceOf(LlmConnectionInUseException.class);
            verify(connectionRepository, never()).delete(any());
        }

        @Test
        void deletesAnUnreferencedConnection() {
            byoEnabled(true);
            WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
            connection.setId(5L);
            connection.setSlug("openai-prod");
            when(connectionRepository.findByIdAndWorkspaceId(5L, 1L)).thenReturn(Optional.of(connection));
            when(modelRepository.existsByConnectionIdAndWorkspaceId(5L, 1L)).thenReturn(false);

            connectionService.delete(workspaceContext, 5L);

            verify(connectionRepository).delete(connection);
            ArgumentCaptor<ConfigAuditEntry> entry = ArgumentCaptor.forClass(ConfigAuditEntry.class);
            verify(configAudit).record(entry.capture());
            assertThat(entry.getValue().entityType()).isEqualTo(ConfigAuditEntityType.WORKSPACE_LLM_CONNECTION);
            assertThat(entry.getValue().action()).isEqualTo(ConfigAuditAction.DELETED);
        }
    }

    @Nested
    class Tenancy {

        @Test
        void throwsNotFoundWhenDeletingAConnectionOwnedByAnotherWorkspace() {
            when(connectionRepository.findByIdAndWorkspaceId(5L, 1L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> connectionService.delete(workspaceContext, 5L))
                    .isInstanceOf(EntityNotFoundException.class);
        }
    }

    @Nested
    class Probe {

        @Test
        void reachableProbeReportsOnlyTheModelCountNeverTheRawList() {
            when(limitDiscovery.probeWorkspaceConnection(1L, 5L))
                    .thenReturn(LlmProbeResultDTO.reachable(List.of("gpt-5", "gpt-5-mini"), 200));

            WorkspaceLlmProbeResultDTO result = connectionService.probe(workspaceContext, 5L);

            assertThat(result.reachable()).isTrue();
            assertThat(result.modelCount()).isEqualTo(2);
        }

        @Test
        void unreachableProbeCarriesTheAdvisoryMessage() {
            when(limitDiscovery.probeWorkspaceConnection(1L, 5L))
                    .thenReturn(LlmProbeResultDTO.unreachable(503, "The provider answered with HTTP 503."));

            WorkspaceLlmProbeResultDTO result = connectionService.probe(workspaceContext, 5L);

            assertThat(result.reachable()).isFalse();
            assertThat(result.modelCount()).isEqualTo(0);
            assertThat(result.message()).isEqualTo("The provider answered with HTTP 503.");
        }
    }
}
