package de.tum.cit.aet.hephaestus.aimodels.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

@ResourceLock(value = LlmCatalogTestFixtures.INSTANCE_SETTINGS, mode = ResourceAccessMode.READ)
class WorkspaceLlmModelControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @BeforeEach
    @AfterEach
    void resetCapabilityProbe() {
        reset(capabilityProbe);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmModelCapabilityProbe capabilityProbe;

    @Autowired
    private LlmModelToolChoiceTests toolChoiceTests;

    @Autowired
    private LlmConnectionRepository llmConnectionRepository;

    @Autowired
    private LlmModelRepository llmModelRepository;

    @Autowired
    private LlmModelWorkspaceGrantRepository llmModelWorkspaceGrantRepository;

    @Autowired
    private WorkspaceLlmModelRepository workspaceLlmModelRepository;

    /** The shared models that this test made. The instance also has those of the tests beside it. */
    private final List<Long> sharedModels = new ArrayList<>();

    private Workspace setupWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Workspace " + slug, slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private WorkspaceLlmConnectionDTO createWorkspaceConnection(Workspace workspace, String slug) {
        return createWorkspaceConnection(workspace, slug, LlmApiProtocol.OPENAI_COMPLETIONS);
    }

    private WorkspaceLlmConnectionDTO createWorkspaceConnection(
            Workspace workspace, String slug, LlmApiProtocol protocol) {
        var request = new CreateWorkspaceLlmConnectionRequestDTO(
                slug,
                "My Provider",
                LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                protocol,
                LlmAuthMode.BEARER,
                "sk-workspace-secret",
                true,
                null);
        return Objects.requireNonNull(webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceLlmConnectionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WorkspaceLlmModelDTO createWorkspaceModel(Workspace workspace, Long connectionId, String slug) {
        var request = new CreateWorkspaceLlmModelRequestDTO(
                slug,
                "My Model",
                "gpt-5-secret-upstream-id",
                null,
                null,
                null,
                null,
                null,
                true,
                PricingMode.NO_CHARGE,
                null,
                null,
                null,
                null,
                "Test-owned model has no per-token charge",
                null);
        return Objects.requireNonNull(webTestClient
                .post()
                .uri(
                        "/workspaces/{slug}/llm/connections/{connectionId}/models",
                        workspace.getWorkspaceSlug(),
                        connectionId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceLlmModelDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private Optional<WorkspaceLlmModelDTO> listedModel(Workspace workspace, Long id) {
        List<WorkspaceLlmModelDTO> listed = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(WorkspaceLlmModelDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(listed).stream()
                .filter(c -> c.id().equals(id))
                .findFirst();
    }

    private void saveGrant(Long modelId, Long workspaceId) {
        LlmModelWorkspaceGrant grant = new LlmModelWorkspaceGrant(modelId, workspaceId);
        grant.setGrantedAt(Instant.now());
        llmModelWorkspaceGrantRepository.save(grant);
    }

    private LlmModel seedInstanceModel(String upstreamId, ModelVisibility visibility, boolean enabled) {
        LlmConnection connection =
                llmConnectionRepository.save(LlmCatalogTestFixtures.connection("instance-conn-" + System.nanoTime()));
        LlmModel model = llmModelRepository.save(LlmCatalogTestFixtures.model(
                connection, "instance-model-" + System.nanoTime(), upstreamId, visibility, enabled));
        sharedModels.add(Objects.requireNonNull(model.getId()));
        return model;
    }

    /** The tests beside this one save models too, so the probe is asked for the models of one workspace. */
    private void verifyNoModelTested(Workspace workspace) {
        verify(capabilityProbe, never())
                .probe(
                        argThat(ref -> ref != null && Objects.equals(workspace.getId(), ref.workspaceId())),
                        any(),
                        anyString());
    }

    /** Every listed model of a workspace, also of another one, and of the shared models only those of this test. */
    private List<AvailableLlmModelDTO> ofThisTest(@Nullable List<AvailableLlmModelDTO> available) {
        return Objects.requireNonNull(available).stream()
                .filter(model -> model.scope() != LlmModelScope.SHARED || sharedModels.contains(model.id()))
                .toList();
    }

    @Test
    @WithAdminUser
    void shouldPersistOwnModelCapabilityAndRefuseAnotherWorkspacesModel() {
        Workspace owner = setupWorkspace("cap-owner");
        var connection = createWorkspaceConnection(owner, "cap-connection", LlmApiProtocol.ANTHROPIC_MESSAGES);
        var model = createWorkspaceModel(owner, connection.id(), "cap-model");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));
        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/models/{id}/capabilities", owner.getWorkspaceSlug(), model.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.forcedToolChoice")
                .isEqualTo(true);
        assertThat(workspaceLlmModelRepository
                        .findByIdAndWorkspaceId(model.id(), owner.getId())
                        .orElseThrow()
                        .getForcedToolChoice())
                .isTrue();
        Workspace other = setupWorkspace("cap-other");
        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/models/{id}/capabilities", other.getWorkspaceSlug(), model.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(workspaceLlmModelRepository
                        .findByIdAndWorkspaceId(model.id(), owner.getId())
                        .orElseThrow()
                        .getForcedToolChoice())
                .isTrue();
    }

    private @Nullable Boolean storedToolChoice(Workspace workspace, Long modelId) {
        return workspaceLlmModelRepository
                .findByIdAndWorkspaceId(modelId, workspace.getId())
                .orElseThrow()
                .getForcedToolChoice();
    }

    private WorkspaceLlmModelDTO setEnabled(Workspace workspace, Long modelId, boolean enabled) {
        return Objects.requireNonNull(webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), modelId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmModelRequestDTO(
                        null, null, null, null, null, null, null, enabled, null, null, null, null, null, null, null,
                        null, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceLlmModelDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    @WithAdminUser
    void shouldTestAWorkspaceModelOnCreateWithItsOwnConnectionAndStoreTheResult() {
        Workspace owner = setupWorkspace("save-test-owner");
        var connection = createWorkspaceConnection(owner, "save-test-connection");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));

        var model = createWorkspaceModel(owner, connection.id(), "save-test-model");

        assertThat(model.forcedToolChoice()).isTrue();
        assertThat(storedToolChoice(owner, model.id())).isTrue();
        verify(capabilityProbe)
                .probe(
                        argThat(ref -> ref != null
                                && ref.scope() == UsageFundingSource.WORKSPACE
                                && owner.getId().equals(ref.workspaceId())
                                && connection.id().equals(ref.connectionId())),
                        any(),
                        anyString());
    }

    @Test
    @WithAdminUser
    void shouldSaveAWorkspaceModelUntestedWhenItsTestDoesNotFinish() {
        Workspace owner = setupWorkspace("save-timeout-owner");
        var connection = createWorkspaceConnection(owner, "save-timeout-connection");
        when(capabilityProbe.probe(any(), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.TIMEOUT));

        var model = createWorkspaceModel(owner, connection.id(), "save-timeout-model");

        assertThat(model.toolChoiceTestError()).isEqualTo(ToolChoiceTestError.TIMEOUT);
        assertThat(storedToolChoice(owner, model.id())).isNull();
    }

    @Test
    @WithAdminUser
    void shouldTestAnUntestedModelWhenItGoesLiveButNotATestedOne() {
        Workspace owner = setupWorkspace("enable-test-owner");
        var connection = createWorkspaceConnection(owner, "enable-test-connection");
        var model = createWorkspaceModel(owner, connection.id(), "enable-test-model");
        assertThat(storedToolChoice(owner, model.id())).isNull();
        setEnabled(owner, model.id(), false);

        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));
        assertThat(setEnabled(owner, model.id(), true).forcedToolChoice()).isTrue();
        assertThat(storedToolChoice(owner, model.id())).isTrue();

        setEnabled(owner, model.id(), false);
        reset(capabilityProbe);
        setEnabled(owner, model.id(), true);
        verifyNoModelTested(owner);
    }

    @Test
    @WithAdminUser
    void shouldKeepTheEarlierResultWhenTheTestAfterAKeyChangeDoesNotFinish() {
        Workspace owner = setupWorkspace("key-timeout");
        var connection = createWorkspaceConnection(owner, "key-timeout-connection");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));
        var model = createWorkspaceModel(owner, connection.id(), "key-timeout-model");
        assertThat(storedToolChoice(owner, model.id())).isTrue();
        reset(capabilityProbe);
        when(capabilityProbe.probe(argThat(ref -> ref != null && model.id().equals(ref.modelId())), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.TIMEOUT));

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/connections/{id}", owner.getWorkspaceSlug(), connection.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmConnectionRequestDTO(null, "sk-timeout-key", null, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // The save commits before the re-test starts, so once the probe ran, any change by the save would show.
        verify(capabilityProbe, timeout(10_000))
                .probe(argThat(ref -> ref != null && model.id().equals(ref.modelId())), any(), anyString());
        assertThat(storedToolChoice(owner, model.id())).isTrue();
    }

    /** Answers only a test of the model sent with the key, and records the workspace of the thread's context. */
    private AtomicReference<@Nullable Long> answerWithKey(Long modelId, String key) {
        AtomicReference<@Nullable Long> contextWorkspace = new AtomicReference<>();
        when(capabilityProbe.probe(
                        argThat(ref -> ref != null && modelId.equals(ref.modelId())),
                        argThat(target -> target != null && key.equals(target.apiKey())),
                        anyString()))
                .thenAnswer(call -> {
                    var context = WorkspaceContextHolder.getContext();
                    contextWorkspace.set(context == null ? null : context.id());
                    return LlmModelCapabilitiesDTO.finished(false);
                });
        return contextWorkspace;
    }

    @Test
    @WithAdminUser
    void shouldTestTheConnectionsModelsAgainWithTheNewKeyUnderItsWorkspaceAfterItsKeyChanges() {
        Workspace owner = setupWorkspace("retest-owner");
        var connection = createWorkspaceConnection(owner, "retest-connection");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));
        var model = createWorkspaceModel(owner, connection.id(), "retest-model");
        assertThat(storedToolChoice(owner, model.id())).isTrue();
        reset(capabilityProbe);
        var contextWorkspace = answerWithKey(model.id(), "sk-retest-key");

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/connections/{id}", owner.getWorkspaceSlug(), connection.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmConnectionRequestDTO(null, "sk-retest-key", null, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(storedToolChoice(owner, model.id())).isFalse());
        assertThat(contextWorkspace.get()).isEqualTo(owner.getId());
    }

    @Test
    @WithAdminUser
    void shouldRetestUnderTheGivenWorkspaceWhenTheCallingThreadHoldsNoContext() {
        Workspace owner = setupWorkspace("retest-context");
        var connection = createWorkspaceConnection(owner, "retest-context-connection");
        var model = createWorkspaceModel(owner, connection.id(), "retest-context-model");
        var contextWorkspace = answerWithKey(model.id(), "sk-workspace-secret");
        // The test thread holds no workspace context, so only the context that the re-test sets itself shows.
        assertThat(WorkspaceContextHolder.getContext()).isNull();

        toolChoiceTests.retestWorkspaceConnection(
                WorkspaceContext.fromWorkspace(owner, Set.of(), null), connection.id());

        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(contextWorkspace.get()).isEqualTo(owner.getId()));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(
                        () -> assertThat(storedToolChoice(owner, model.id())).isFalse());
    }

    @Test
    @WithAdminUser
    void shouldNeitherClearNorTestTheModelsOfAnotherWorkspacesConnectionWhenItsKeyIsSentThroughThisWorkspace() {
        Workspace owner = setupWorkspace("foreign-key-owner");
        Workspace other = setupWorkspace("foreign-key-other");
        var otherConnection = createWorkspaceConnection(other, "foreign-key-other-connection");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));
        var otherModel = createWorkspaceModel(other, otherConnection.id(), "foreign-key-other-model");
        assertThat(storedToolChoice(other, otherModel.id())).isTrue();
        reset(capabilityProbe);

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/connections/{id}", owner.getWorkspaceSlug(), otherConnection.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmConnectionRequestDTO(null, "sk-foreign-key", null, null, null, null))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(storedToolChoice(other, otherModel.id())).isTrue();
        verifyNoModelTested(owner);
        verifyNoModelTested(other);
    }

    @Test
    @WithMentorUser
    void shouldRefuseCapabilityProbeWhenTheCallerIsNotAWorkspaceAdmin() {
        Workspace owner = setupWorkspace("cap-member");
        ensureMembership(owner, persistUser("mentor"), WorkspaceRole.MEMBER);
        webTestClient
                .put()
                .uri("/workspaces/{slug}/llm/models/1/capabilities", owner.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        verifyNoModelTested(owner);
    }

    @Test
    @WithAdminUser
    void workspaceAdminCanCreateListUpdateAndDeleteAModel() {
        Workspace workspace = setupWorkspace("wsmodel-crud-ws");
        WorkspaceLlmConnectionDTO connection = createWorkspaceConnection(workspace, "conn-1");
        WorkspaceLlmModelDTO created = createWorkspaceModel(workspace, connection.id(), "model-1");

        assertThat(created).isNotNull();
        assertThat(created.slug()).isEqualTo("model-1");
        assertThat(created.readiness())
                .as("an enabled, priced workspace model whose output limit is unknown")
                .isEqualTo(LlmModelReadiness.LIMITS_MISSING);

        assertThat(listedModel(workspace, created.id()))
                .map(WorkspaceLlmModelDTO::slug)
                .contains("model-1");

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1);

        var updateRequest = new UpdateWorkspaceLlmModelRequestDTO(
                "Renamed Model",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(updateRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("Renamed Model");

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(listedModel(workspace, created.id())).isEmpty();
    }

    @Test
    @WithAdminUser
    void workspaceAdminDeclaresDataHandlingAndTheTierIsDerivedOnEveryRead() {
        Workspace workspace = setupWorkspace("wsmodel-declared-ws");
        WorkspaceLlmConnectionDTO connection = createWorkspaceConnection(workspace, "conn-declared");
        var request = new CreateWorkspaceLlmModelRequestDTO(
                "declared-model",
                "Declared Model",
                "gpt-5-secret-upstream-id",
                null,
                null,
                null,
                LlmDataOperator.PROVIDER,
                "EU region, DPA renews next spring",
                true,
                PricingMode.NO_CHARGE,
                null,
                null,
                null,
                null,
                "Test-owned model has no per-token charge",
                AiModelBrand.QWEN);
        WorkspaceLlmModelDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri(
                        "/workspaces/{slug}/llm/connections/{connectionId}/models",
                        workspace.getWorkspaceSlug(),
                        connection.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(WorkspaceLlmModelDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(created.operatedBy()).isEqualTo(LlmDataOperator.PROVIDER);
        assertThat(created.dataHandlingNote()).isEqualTo("EU region, DPA renews next spring");
        assertThat(created.dataHandlingTier()).isEqualTo(DataHandlingTier.CLOUD);
        assertThat(created.brand()).isEqualTo(AiModelBrand.QWEN);
        assertThat(workspaceLlmModelRepository
                        .findByIdAndWorkspaceId(created.id(), workspace.getId())
                        .orElseThrow()
                        .getBrand())
                .isEqualTo(AiModelBrand.QWEN);

        DataHandlingFacts stored = workspaceLlmModelRepository
                .findByIdAndWorkspaceId(created.id(), workspace.getId())
                .orElseThrow()
                .getDataHandling();
        assertThat(stored.getOperatedBy()).isEqualTo(LlmDataOperator.PROVIDER);
        assertThat(stored.getNote()).isEqualTo("EU region, DPA renews next spring");

        // The declaration is replaced wholesale: an update naming only the operator drops the note.
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("operatedBy", "PROVIDER"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.dataHandlingNote")
                .doesNotExist()
                .jsonPath("$.dataHandlingTier")
                .isEqualTo("CLOUD")
                .jsonPath("$.brand")
                .isEqualTo("QWEN");

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), created.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmModelRequestDTO(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                        true, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.operatedBy")
                .doesNotExist()
                .jsonPath("$.dataHandlingTier")
                .isEqualTo("UNDECLARED");
    }

    @Test
    @WithAdminUser
    void anAdminOfAnotherWorkspaceCannotReachThisWorkspacesModels() {
        Workspace workspaceA = setupWorkspace("wsmodel-tenancy-a");
        WorkspaceLlmConnectionDTO connectionA = createWorkspaceConnection(workspaceA, "conn-a");
        WorkspaceLlmModelDTO modelInA = createWorkspaceModel(workspaceA, connectionA.id(), "model-a");

        User ownerB = persistUser("wsmodel-tenancy-owner-b");
        Workspace workspaceB =
                createWorkspace("wsmodel-tenancy-b", "Tenancy B", "wsmodel-tenancy-org-b", AccountType.ORG, ownerB);
        ensureAdminMembership(workspaceB);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/llm/models/{id}", workspaceB.getWorkspaceSlug(), modelInA.id())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(workspaceLlmModelRepository.findById(modelInA.id())).isPresent();
    }

    @Test
    @WithAdminUser
    void availableModelsShowsPublicInstanceModelAndOwnBYOModel() {
        Workspace workspace = setupWorkspace("avail-basic-ws");
        seedInstanceModel("gpt-5-public-upstream", ModelVisibility.PUBLIC, true);
        WorkspaceLlmConnectionDTO connection = createWorkspaceConnection(workspace, "conn-1");
        createWorkspaceModel(workspace, connection.id(), "my-model");

        List<AvailableLlmModelDTO> available = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<AvailableLlmModelDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(ofThisTest(available)).hasSize(2);
        assertThat(ofThisTest(available))
                .extracting(AvailableLlmModelDTO::scope)
                .containsExactlyInAnyOrder(LlmModelScope.SHARED, LlmModelScope.WORKSPACE);
    }

    @Test
    @WithAdminUser
    void shouldNameThePurposesEachAvailableModelCanServeWhenListed() {
        Workspace workspace = setupWorkspace("avail-purpose-ws");
        LlmModel chat = seedInstanceModel("gpt-5-purpose-upstream", ModelVisibility.PUBLIC, true);

        List<AvailableLlmModelDTO> available = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<AvailableLlmModelDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(available)
                .filteredOn(model -> model.id().equals(chat.getId()))
                .singleElement()
                .extracting(AvailableLlmModelDTO::purposes)
                .isEqualTo(List.of(ModelPurpose.PRACTICE_REVIEW, ModelPurpose.CONVERSATION));
    }

    @Test
    @WithAdminUser
    void availableModelsHidesAGrantedInstanceModelNotGrantedToThisWorkspace() {
        Workspace workspace = setupWorkspace("avail-grant-ws");
        LlmModel grantedElsewhere = seedInstanceModel("gpt-5-granted-upstream", ModelVisibility.GRANTED, true);
        User otherOwner = persistUser("avail-grant-other-owner");
        Workspace otherWorkspace =
                createWorkspace("avail-grant-other-ws", "Other", "avail-grant-other-org", AccountType.ORG, otherOwner);
        saveGrant(grantedElsewhere.getId(), otherWorkspace.getId());

        List<AvailableLlmModelDTO> available = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<AvailableLlmModelDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(ofThisTest(available)).isEmpty();
    }

    @Test
    @WithAdminUser
    void availableModelsShowsAGrantedInstanceModelOnceGrantedToThisWorkspace() {
        Workspace workspace = setupWorkspace("avail-grant-yes-ws");
        LlmModel granted = seedInstanceModel("gpt-5-granted-yes-upstream", ModelVisibility.GRANTED, true);
        saveGrant(granted.getId(), workspace.getId());

        List<AvailableLlmModelDTO> available = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<AvailableLlmModelDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(ofThisTest(available))
                .singleElement()
                .extracting(AvailableLlmModelDTO::id)
                .isEqualTo(granted.getId());
    }

    @Test
    @WithAdminUser
    void availableModelsHidesADisabledInstanceModelAndADisabledOwnModel() {
        Workspace workspace = setupWorkspace("avail-disabled-ws");
        seedInstanceModel("gpt-5-disabled-upstream", ModelVisibility.PUBLIC, false);
        WorkspaceLlmConnectionDTO connection = createWorkspaceConnection(workspace, "conn-1");
        WorkspaceLlmModelDTO ownModel = createWorkspaceModel(workspace, connection.id(), "own-model");
        webTestClient
                .patch()
                .uri("/workspaces/{slug}/llm/models/{id}", workspace.getWorkspaceSlug(), ownModel.id())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateWorkspaceLlmModelRequestDTO(
                        null, null, null, null, null, null, null, false, null, null, null, null, null, null, null, null,
                        null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        List<AvailableLlmModelDTO> available = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<AvailableLlmModelDTO>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(ofThisTest(available)).isEmpty();
    }

    @Test
    @WithAdminUser
    void availableModelsResponseNeverContainsUpstreamModelIdBaseUrlOrKeyFields() {
        Workspace workspace = setupWorkspace("avail-redact-ws");
        seedInstanceModel("gpt-5-must-not-leak-upstream", ModelVisibility.PUBLIC, true);
        WorkspaceLlmConnectionDTO connection = createWorkspaceConnection(workspace, "conn-1");
        createWorkspaceModel(workspace, connection.id(), "my-model");

        String body = webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(body).isNotNull();
        assertThat(body).doesNotContain("upstreamModelId");
        assertThat(body).doesNotContain("baseUrl");
        assertThat(body).doesNotContain("apiKey");
        assertThat(body).doesNotContain("gpt-5-must-not-leak-upstream");
        assertThat(body).doesNotContain("gpt-5-secret-upstream-id");
        assertThat(body).doesNotContain("sk-workspace-secret");
    }

    @Test
    @WithMentorUser
    void aWorkspaceMemberCannotReachAnyModelEndpoint() {
        Workspace workspace = setupWorkspace("wsmodel-member-ws");
        User member = persistUser("mentor");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        String slug = workspace.getWorkspaceSlug();

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/available-models", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections/{connectionId}/models", slug, 1)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                // A raw map, not the request record: authorization runs before body binding, so the
                // body only has to be well-formed JSON for the 403 to be the assertion that fails first.
                .bodyValue(Map.of("displayName", "Member Model", "upstreamModelId", "gpt-5"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/llm/models/{id}", slug, 1)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithMentorUser
    void shouldNotFindAnotherWorkspaceButStillAdmitTheAdminOfTheirOwn() {
        // A genuine (non-superadmin) workspace ADMIN — @WithAdminUser carries the instance-wide
        // app_admin elevation, which would let this call through for the wrong reason.
        User admin = persistUser("mentor");
        Workspace own = createWorkspace("wsmodel-own-ws", "Own", "wsmodel-own-org", AccountType.ORG, admin);
        ensureMembership(own, admin, WorkspaceRole.ADMIN);

        Workspace other = createWorkspace(
                "wsmodel-other-ws", "Other", "wsmodel-other-org", AccountType.ORG, persistUser("wsmodel-other-owner"));

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", other.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", own.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }
}
