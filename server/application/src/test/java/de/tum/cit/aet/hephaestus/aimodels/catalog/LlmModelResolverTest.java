package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class LlmModelResolverTest extends BaseUnitTest {

    private static final SystemSecrets SECRETS = TestSystemSecrets.systemSecrets("0123456789abcdef0123456789abcdef");

    @Mock
    private LlmConnectionRepository instanceConnections;

    @Mock
    private WorkspaceLlmConnectionRepository workspaceConnections;

    @Mock
    private LlmModelRepository instanceModels;

    @Mock
    private WorkspaceLlmModelRepository workspaceModels;

    @Mock
    private LlmModelWorkspaceGrantRepository grants;

    private LlmModelResolver resolver;

    private LlmConnection connection;
    private LlmModel model;

    @BeforeEach
    void setUp() {
        resolver = new LlmModelResolver(
                instanceConnections, workspaceConnections, instanceModels, workspaceModels, grants, SECRETS, mock());
        connection = new LlmConnection();
        connection.setId(10L);
        connection.setSlug("primary");
        connection.setEnabled(true);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_RESPONSES);
        connection.setBaseUrl("https://api.example.test/v1");
        connection.setAuthMode(LlmAuthMode.BEARER);
        connection.replaceApiKey("secret", SECRETS);
        model = new LlmModel();
        model.setId(20L);
        model.setUpstreamModelId("gpt-test");
        model.setCallPoolId(1L);
        model.setConnection(connection);
        model.setEnabled(true);
        model.setVisibility(ModelVisibility.PUBLIC);
        lenient().when(instanceConnections.findById(10L)).thenReturn(Optional.of(connection));
        lenient().when(instanceModels.findById(20L)).thenReturn(Optional.of(model));
    }

    @Test
    void shouldNameTheExactVisibleModelInTheReview() {
        model.setDisplayName("Shared review model");
        when(instanceModels.findVisibleById(20L, 30L)).thenReturn(Optional.of(model));

        assertThat(resolver.recordedModelName(30L, "instance:20", "gpt-test")).isEqualTo("Shared review model");
        assertThat(resolver.recordedModelName(30L, "instance:20", "older-model"))
                .isEqualTo("older-model");
    }

    @Test
    void shouldUseTheRecordedNameOrPlainTextWhenTheModelWasDeleted() {
        assertThat(resolver.recordedModelName(30L, "instance:21", "former-model"))
                .isEqualTo("former-model");
        assertThat(resolver.recordedModelName(30L, "instance:21", null)).isEqualTo("Model is no longer set up");
    }

    @Test
    void shouldKeepTheRecordedNameWhenARenamedModelIsNoLongerShared() {
        model.setDisplayName("New private name");
        model.setVisibility(ModelVisibility.GRANTED);

        assertThat(resolver.recordedModelName(30L, "instance:20", "gpt-test")).isEqualTo("gpt-test");
        assertThat(resolver.recordedModelName(30L, "instance:20", null)).isEqualTo("Model is no longer set up");
    }

    private static WorkspaceModelAssignment binding() {
        Workspace workspace = new Workspace();
        workspace.setId(30L);
        WorkspaceModelAssignment binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        return binding;
    }

    /**
     * Every field of the credential is the same shape as its neighbour, so a swapped {@code baseUrl}
     * and {@code apiProtocol} still produces a non-null credential that talks to the wrong provider.
     */
    @Test
    void shouldResolveEveryCredentialFieldForAnActivePublicInstanceModel() {
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 20L, 30L);

        LlmModelResolver.ProxyCredential credential = resolver.resolveProxyCredential(ref);

        assertThat(credential).isNotNull();
        assertThat(credential.baseUrl()).isEqualTo("https://api.example.test/v1");
        assertThat(credential.apiProtocol()).isEqualTo("openai-responses");
        assertThat(credential.authMode()).isEqualTo(LlmAuthMode.BEARER);
        // The model's upstream id, not the catalog's own — the provider has never heard of our ids.
        assertThat(credential.upstreamModelId()).isEqualTo("gpt-test");
        assertThat(credential.apiKey()).isEqualTo("secret");
    }

    /**
     * An empty {@code Authorization: Bearer} header is a request the provider rejects with a confusing
     * 401, whereas no key at all lets the proxy fall through to unauthenticated access.
     */
    @Test
    void shouldReportABlankApiKeyAsNoCredentialAtAll() {
        connection.replaceApiKey("   ", SECRETS);
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 20L, 30L);

        LlmModelResolver.ProxyCredential credential = resolver.resolveProxyCredential(ref);

        assertThat(credential).isNotNull();
        assertThat(credential.apiKey()).isNull();
    }

    @Test
    void shouldRejectDisabledInstanceModelEvenWhenConnectionIsActive() {
        model.setEnabled(false);
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 20L, 30L);
        assertThat(resolver.resolveProxyCredential(ref)).isNull();
    }

    @Test
    void shouldRefuseUndeclaredOrMismatchedModelsForATierSlot() {
        var binding = binding();
        binding.setInstanceModel(model);
        binding.setDataHandlingTier(DataHandlingTier.IN_HOUSE);
        assertThat(resolver.isAvailable(binding)).isFalse();
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        assertThat(resolver.isAvailable(binding)).isFalse();
        assertThatThrownBy(() -> resolver.resolve(binding)).isInstanceOf(IllegalStateException.class);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null));
        assertThat(resolver.isAvailable(binding)).isTrue();
    }

    @Test
    void shouldRefuseAStricterModelInALooserSlotBecauseTheSlotRuleIsExact() {
        var binding = binding();
        binding.setInstanceModel(model);
        binding.setDataHandlingTier(DataHandlingTier.CLOUD);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null));
        assertThat(resolver.isAvailable(binding)).isFalse();
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        assertThat(resolver.isAvailable(binding)).isTrue();
    }

    @Test
    void shouldAcceptAnyModelInTheUndeclaredSlot() {
        var binding = binding();
        binding.setInstanceModel(model);
        assertThat(binding.getDataHandlingTier()).isEqualTo(DataHandlingTier.UNDECLARED);
        assertThat(resolver.isAvailable(binding)).isTrue();
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        assertThat(resolver.isAvailable(binding)).isTrue();
    }

    @Test
    void shouldReportTheModelsDerivedTierForAConnectionRef() {
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 20L, 30L);
        assertThat(resolver.dataHandlingTier(ref)).contains(DataHandlingTier.UNDECLARED);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        assertThat(resolver.dataHandlingTier(ref)).contains(DataHandlingTier.CLOUD);
        assertThat(resolver.dataHandlingTier(LlmModelResolver.ConnectionRef.NONE))
                .isEmpty();
    }

    @Test
    void shouldRejectDisabledModelBeforeBuildingRuntimeConfiguration() {
        model.setEnabled(false);
        WorkspaceModelAssignment binding = binding();
        binding.setInstanceModel(model);

        assertThatThrownBy(() -> resolver.resolve(binding))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not available");
    }

    @Test
    void shouldRejectCatalogSnapshotWithoutModelIdentity() {
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, null, null);
        assertThat(resolver.resolveProxyCredential(ref)).isNull();
    }

    @Test
    void shouldRejectRevokedGrantedInstanceModel() {
        model.setVisibility(ModelVisibility.GRANTED);
        when(grants.existsByIdModelIdAndIdWorkspaceId(20L, 30L)).thenReturn(false);
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 10L, 20L, 30L);
        assertThat(resolver.resolveProxyCredential(ref)).isNull();
    }

    @Test
    void shouldRejectWorkspaceModelOwnedByAnotherWorkspace() {
        Workspace owner = new Workspace();
        owner.setId(31L);
        WorkspaceLlmConnection workspaceConnection = new WorkspaceLlmConnection();
        workspaceConnection.setId(11L);
        workspaceConnection.setWorkspaceId(owner.getId());
        workspaceConnection.setEnabled(true);
        WorkspaceLlmModel workspaceModel = new WorkspaceLlmModel();
        workspaceModel.setId(21L);
        workspaceModel.setWorkspaceId(owner.getId());
        workspaceModel.setConnection(workspaceConnection);
        workspaceModel.setEnabled(true);
        var ref = new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 11L, 21L, 30L);
        assertThat(resolver.resolveProxyCredential(ref)).isNull();
    }

    @Test
    void shouldRefuseABindingToAWorkspaceModelOfAnotherWorkspace() {
        WorkspaceLlmConnection workspaceConnection = new WorkspaceLlmConnection();
        workspaceConnection.setId(11L);
        workspaceConnection.setWorkspaceId(31L);
        workspaceConnection.setEnabled(true);
        WorkspaceLlmModel workspaceModel = new WorkspaceLlmModel();
        workspaceModel.setId(21L);
        workspaceModel.setWorkspaceId(31L);
        workspaceModel.setConnection(workspaceConnection);
        workspaceModel.setEnabled(true);
        WorkspaceModelAssignment binding = binding();
        binding.setWorkspaceModel(workspaceModel);

        assertThat(resolver.isAvailable(binding)).isFalse();

        workspaceConnection.setWorkspaceId(30L);
        workspaceModel.setWorkspaceId(30L);
        assertThat(resolver.isAvailable(binding)).isTrue();
    }

    @Test
    void shouldRejectBindingWithoutACatalogModel() {
        WorkspaceModelAssignment binding = binding(); // neither instance nor workspace model set

        assertThatThrownBy(() -> resolver.resolve(binding))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bind");
    }

    @Test
    void shouldNotResolveLegacyProxyCredential() {
        assertThat(resolver.resolveProxyCredential(LlmModelResolver.ConnectionRef.NONE))
                .isNull();
    }
}
