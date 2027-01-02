package de.tum.cit.aet.hephaestus.ai.budgets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.CompleteLlmModelPriceRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.CreateLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelDTO;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelReadiness;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelService;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelPriceRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.UpdateLlmModelSharingRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AiModelBrand;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class LlmModelAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @BeforeEach
    @AfterEach
    void resetCapabilityProbe() {
        reset(capabilityProbe);
    }

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private LlmModelCapabilityProbe capabilityProbe;

    @Autowired
    private LlmConnectionRepository llmConnectionRepository;

    @Autowired
    private WorkspaceModelAssignmentRepository modelAssignmentRepository;

    @Autowired
    private LlmModelRepository llmModelRepository;

    @Autowired
    private LlmModelService models;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private LlmConnection seedConnection() {
        return llmConnectionRepository.save(LlmCatalogTestFixtures.connection("conn-" + System.nanoTime()));
    }

    private LlmModelDTO createModel(Long connectionId, String slug) {
        // Models start inactive until an explicit price declaration is supplied.
        var request = new CreateLlmModelRequestDTO(
                slug, "Test Model", "gpt-5", null, null, null, null, null, false, null, null);
        return Objects.requireNonNull(webTestClient
                .post()
                .uri("/admin/llm/connections/{connectionId}/models", connectionId)
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldPersistAProbedCapabilityOnlyForAnInstanceAdmin() {
        var connection = seedConnection();
        var model = createModel(connection.getId(), "cap-model");
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(false));
        webTestClient
                .put()
                .uri("/admin/llm/models/{id}/capabilities", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.forcedToolChoice")
                .isEqualTo(false);
        assertThat(llmModelRepository.findById(model.id()).orElseThrow().getForcedToolChoice())
                .isFalse();
    }

    @Test
    void shouldStoreTheResultOfTheTestThatCreatingAModelRuns() {
        var connection = seedConnection();
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(true));

        var created = createModel(connection.getId(), "tested-on-create");

        assertThat(created.forcedToolChoice()).isTrue();
        assertThat(created.toolChoiceTestError()).isNull();
        assertThat(llmModelRepository.findById(created.id()).orElseThrow().getForcedToolChoice())
                .isTrue();
    }

    @Test
    void shouldStoreUnsupportedOnlyWhenTheModelRejectsTheRequiredTool() {
        var connection = seedConnection();
        when(capabilityProbe.probe(any(), any(), anyString())).thenReturn(LlmModelCapabilitiesDTO.finished(false));
        var rejected = createModel(connection.getId(), "rejects-the-tool");
        assertThat(llmModelRepository.findById(rejected.id()).orElseThrow().getForcedToolChoice())
                .isFalse();

        when(capabilityProbe.probe(any(), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.NO_CALL));
        // A second connection: a connection holds each upstream model once, and createModel always asks for gpt-5.
        var answeredWithoutCall = createModel(seedConnection().getId(), "answers-without-the-call");
        assertThat(answeredWithoutCall.toolChoiceTestError()).isEqualTo(ToolChoiceTestError.NO_CALL);
        assertThat(llmModelRepository
                        .findById(answeredWithoutCall.id())
                        .orElseThrow()
                        .getForcedToolChoice())
                .isNull();
    }

    @Test
    void shouldSaveTheModelUntestedWhenItsTestDoesNotFinish() {
        var connection = seedConnection();
        when(capabilityProbe.probe(any(), any(), anyString()))
                .thenReturn(LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.AUTH));

        var created = createModel(connection.getId(), "untested-on-create");

        assertThat(created.forcedToolChoice()).isNull();
        assertThat(created.toolChoiceTestError()).isEqualTo(ToolChoiceTestError.AUTH);
        assertThat(llmModelRepository.findById(created.id()).orElseThrow().getForcedToolChoice())
                .isNull();
    }

    @Test
    void shouldRefuseCapabilityProbeWhenTheCallerIsNotAnInstanceAdmin() {
        // A missing model is never probed, so only a stored one shows that the refusal comes first.
        var model = llmModelRepository.save(LlmCatalogTestFixtures.model(seedConnection(), "not-probed", "gpt-5"));
        webTestClient
                .put()
                .uri("/admin/llm/models/{id}/capabilities", model.getId())
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        verifyNoInteractions(capabilityProbe);
    }

    @Test
    void shouldStoreAReasoningEffortAndRefuseOneOutsideTheScale() {
        LlmConnection connection = seedConnection();
        LlmModelDTO created = createModel(connection.getId(), "gpt-5-effort");

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reasoningEffort\":\"XHIGH\"}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reasoningEffort")
                .isEqualTo("XHIGH");

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"reasoningEffort\":\"EXTREME\"}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"clearReasoningEffort\":true}")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.reasoningEffort")
                .doesNotExist();
    }

    @Test
    void appAdminCanCreateListUpdateAndDeleteAModel() {
        LlmConnection connection = seedConnection();
        LlmModelDTO created = createModel(connection.getId(), "gpt-5-eu");
        assertThat(created).isNotNull();
        assertThat(created.slug()).isEqualTo("gpt-5-eu");
        assertThat(created.visibility()).isEqualTo(ModelVisibility.GRANTED);
        assertThat(created.currentPrice()).isNull();

        assertThat(listedModel(created.id())).map(LlmModelDTO::slug).contains("gpt-5-eu");

        webTestClient
                .get()
                .uri("/admin/llm/models")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1);

        var updateRequest = new UpdateLlmModelRequestDTO(
                "Renamed Model", null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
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
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(listedModel(created.id())).isEmpty();
        assertThat(jdbc.queryForList(
                        """
                SELECT details::jsonb ->> 'slug' FROM auth_event
                WHERE event_type = 'LLM_MODEL_DELETED'
                    AND details::jsonb ->> 'modelId' = ?
                    AND details::jsonb ->> 'connectionId' = ?
                """,
                        String.class,
                        created.id().toString(),
                        connection.getId().toString()))
                .containsExactly(created.slug());
    }

    @Test
    void appAdminDeclaresDataHandlingAndTheTierIsDerivedOnEveryRead() {
        LlmConnection connection = seedConnection();
        var request = new CreateLlmModelRequestDTO(
                "declared-model",
                "Declared Model",
                "gpt-5",
                null,
                null,
                null,
                LlmDataOperator.PROVIDER,
                "EU region, DPA renews next spring",
                false,
                AiModelBrand.OPENAI,
                null);
        LlmModelDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri("/admin/llm/connections/{connectionId}/models", connection.getId())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(created.operatedBy()).isEqualTo(LlmDataOperator.PROVIDER);
        assertThat(created.dataHandlingNote()).isEqualTo("EU region, DPA renews next spring");
        assertThat(created.dataHandlingTier()).isEqualTo(DataHandlingTier.CLOUD);
        assertThat(created.brand()).isEqualTo(AiModelBrand.OPENAI);
        assertThat(llmModelRepository.findById(created.id()).orElseThrow().getBrand())
                .isEqualTo(AiModelBrand.OPENAI);

        DataHandlingFacts stored =
                llmModelRepository.findById(created.id()).orElseThrow().getDataHandling();
        assertThat(stored.getOperatedBy()).isEqualTo(LlmDataOperator.PROVIDER);
        assertThat(stored.getNote()).isEqualTo("EU region, DPA renews next spring");

        // The declaration is replaced wholesale: an update naming only the operator drops the note.
        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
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
                .isEqualTo("OPENAI");

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelRequestDTO(
                        null, null, null, null, null, null, null, null, null, null, true, null, null, null, null))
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
    void activatingADeclaredModelWithItsDeclarationKeepsTheTier() {
        // The instance console activates in a second request after the price is set; that request
        // carries the declaration again because an update replaces the facts wholesale.
        LlmConnection connection = seedConnection();
        var request = new CreateLlmModelRequestDTO(
                "activated-model",
                "Activated Model",
                "gpt-5",
                null,
                null,
                null,
                LlmDataOperator.OWN_ORGANISATION,
                null,
                false,
                null,
                null);
        LlmModelDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri("/admin/llm/connections/{connectionId}/models", connection.getId())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody());

        webTestClient
                .put()
                .uri("/admin/llm/models/{id}/price", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelPriceRequestDTO(
                        PricingMode.NO_CHARGE, null, null, null, null, "Self-hosted, no per-token charge"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelRequestDTO(
                        null,
                        null,
                        null,
                        null,
                        null,
                        LlmDataOperator.OWN_ORGANISATION,
                        null,
                        true,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        LlmModelDTO updated = listedModel(created.id()).orElseThrow();
        assertThat(updated.enabled()).isTrue();
        assertThat(updated.dataHandlingTier()).isEqualTo(DataHandlingTier.IN_HOUSE);
    }

    @Test
    void shouldCompleteOnlyTheNamedModelsPriceAsInstanceAdmin() {
        var workspace =
                createWorkspace("price-admin", "Price admin", "price-org", AccountType.ORG, persistUser("price-owner"));
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        var model = createModel(seedConnection().getId(), "repair-model");
        var other = createModel(seedConnection().getId(), "other-model");
        var price = models.updatePrice(
                model.id(),
                new UpdateLlmModelPriceRequestDTO(
                        PricingMode.PRICED, BigDecimal.ONE, BigDecimal.TEN, null, null, null));
        var body = new CompleteLlmModelPriceRequestDTO(BigDecimal.ZERO, BigDecimal.ONE);
        completePrice(MENTOR_TOKEN, model.id(), price.getId(), body)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        completePrice(ADMIN_TOKEN, other.id(), price.getId(), body)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        completePrice(ADMIN_TOKEN, model.id(), price.getId(), new CompleteLlmModelPriceRequestDTO(null, null))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/admin/llm/models/{id}/prices/incomplete", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(price.getId());

        transactions.executeWithoutResult(status -> {
            models.completePrice(model.id(), price.getId(), body);
            assertThat(completions(price.getId())).isOne();
            status.setRollbackOnly();
        });
        assertThat(completions(price.getId())).isZero();
        assertThat(Objects.requireNonNull(models.currentPrice(model.id())).getPer1mCacheReadUsd())
                .isNull();

        completePrice(ADMIN_TOKEN, model.id(), price.getId(), body)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.per1mCacheReadUsd")
                .isEqualTo(0);
        completePrice(ADMIN_TOKEN, model.id(), price.getId(), body)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(completions(price.getId())).isOne();
    }

    @Test
    void shouldSaveOneRateWhenTwoAdminsFillTheSameRateAtOnce() throws Exception {
        var model = createModel(seedConnection().getId(), "contested-model");
        var price = models.updatePrice(
                model.id(),
                new UpdateLlmModelPriceRequestDTO(
                        PricingMode.PRICED, BigDecimal.ONE, BigDecimal.TEN, null, null, null));
        var start = new CyclicBarrier(2);
        List<Integer> statuses;
        try (var admins = Executors.newFixedThreadPool(2)) {
            var fills = Stream.of(BigDecimal.ONE, BigDecimal.TWO)
                    .map(rate -> admins.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return completePrice(
                                        ADMIN_TOKEN,
                                        model.id(),
                                        price.getId(),
                                        new CompleteLlmModelPriceRequestDTO(rate, null))
                                .returnResult(Void.class)
                                .getStatus()
                                .value();
                    }))
                    .toList();
            statuses =
                    List.of(fills.get(0).get(30, TimeUnit.SECONDS), fills.get(1).get(30, TimeUnit.SECONDS));
        }

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(Objects.requireNonNull(models.currentPrice(model.id())).getPer1mCacheReadUsd())
                .isEqualByComparingTo(statuses.get(0) == 200 ? "1" : "2");
        assertThat(completions(price.getId())).isOne();
    }

    private WebTestClient.ResponseSpec completePrice(
            String token, Long modelId, Long priceId, CompleteLlmModelPriceRequestDTO body) {
        return webTestClient
                .put()
                .uri("/admin/llm/models/{id}/prices/{priceId}/cache-rates", modelId, priceId)
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    private int completions(Long priceId) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM auth_event WHERE event_type = 'LLM_MODEL_PRICE_CHANGED'
                AND details::jsonb ->> 'action' = 'complete' AND details::jsonb ->> 'priceId' = ?
                """, Integer.class, priceId.toString()));
    }

    @Test
    void repricingTwiceSupersedesAndListReturnsOnlyTheCurrentPrice() {
        LlmConnection connection = seedConnection();
        LlmModelDTO model = createModel(connection.getId(), "reprice-model");

        var firstPrice = new UpdateLlmModelPriceRequestDTO(
                PricingMode.PRICED, new BigDecimal("1.00"), new BigDecimal("2.00"), null, null, null);
        webTestClient
                .put()
                .uri("/admin/llm/models/{id}/price", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(firstPrice)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        var secondPrice = new UpdateLlmModelPriceRequestDTO(
                PricingMode.PRICED, new BigDecimal("3.00"), new BigDecimal("4.00"), null, null, null);
        LlmModelDTO afterSecondPrice = webTestClient
                .put()
                .uri("/admin/llm/models/{id}/price", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(secondPrice)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterSecondPrice).isNotNull();
        assertThat(afterSecondPrice.currentPrice()).isNotNull();
        assertThat(afterSecondPrice.currentPrice().per1mInputUsd()).isEqualByComparingTo("3.00");
        assertThat(afterSecondPrice.currentPrice().per1mOutputUsd()).isEqualByComparingTo("4.00");

        LlmModelDTO fetched = listedModel(model.id()).orElseThrow();
        assertThat(fetched).isNotNull();
        assertThat(Objects.requireNonNull(fetched.currentPrice()).per1mInputUsd())
                .isEqualByComparingTo("3.00");
    }

    @Test
    void shouldReportWhyAnInstanceModelCannotRunUntilItIsPricedOnAndShared() {
        LlmConnection connection = seedConnection();
        var request = new CreateLlmModelRequestDTO(
                "readiness-model",
                "Readiness Model",
                "custom-model",
                200_000,
                8_192,
                null,
                null,
                null,
                false,
                null,
                null);
        LlmModelDTO created = Objects.requireNonNull(webTestClient
                .post()
                .uri("/admin/llm/connections/{connectionId}/models", connection.getId())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(created.readiness()).isEqualTo(LlmModelReadiness.PRICE_MISSING);

        webTestClient
                .put()
                .uri("/admin/llm/models/{id}/price", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelPriceRequestDTO(
                        PricingMode.NO_CHARGE, null, null, null, null, "Self-hosted, no per-token charge"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(listedModel(created.id()).orElseThrow().readiness()).isEqualTo(LlmModelReadiness.OFF);

        webTestClient
                .patch()
                .uri("/admin/llm/models/{id}", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelRequestDTO(
                        null, null, null, null, null, null, null, true, null, null, null, null, null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(listedModel(created.id()).orElseThrow().readiness())
                .as("a model shared with selected workspaces that names none")
                .isEqualTo(LlmModelReadiness.NO_WORKSPACE_ACCESS);

        LlmModelDTO shared = Objects.requireNonNull(webTestClient
                .put()
                .uri("/admin/llm/models/{id}/sharing", created.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdateLlmModelSharingRequestDTO(ModelVisibility.PUBLIC, List.of()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody());
        assertThat(shared.readiness()).isEqualTo(LlmModelReadiness.READY);
    }

    @Test
    void sharingWithASelectedWorkspaceSetRoundTrips() {
        LlmConnection connection = seedConnection();
        LlmModelDTO model = createModel(connection.getId(), "sharing-model");

        ProviderUser owner = persistUser("sharing-owner");
        Workspace workspaceA = createWorkspace("sharing-ws-a", "Sharing A", "sharing-org-a", AccountType.ORG, owner);
        ProviderUser ownerB = persistUser("sharing-owner-b");
        Workspace workspaceB = createWorkspace("sharing-ws-b", "Sharing B", "sharing-org-b", AccountType.ORG, ownerB);

        var grantRequest = new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of(workspaceA.getId()));
        LlmModelDTO afterGrant = webTestClient
                .put()
                .uri("/admin/llm/models/{id}/sharing", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(grantRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(afterGrant).isNotNull();
        assertThat(afterGrant.visibility()).isEqualTo(ModelVisibility.GRANTED);
        assertThat(afterGrant.grantedWorkspaceIds()).containsExactly(workspaceA.getId());
        assertThat(afterGrant.grantedWorkspaceIds()).doesNotContain(workspaceB.getId());

        var replaceRequest = new UpdateLlmModelSharingRequestDTO(ModelVisibility.GRANTED, List.of(workspaceB.getId()));
        LlmModelDTO afterReplace = webTestClient
                .put()
                .uri("/admin/llm/models/{id}/sharing", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(replaceRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(afterReplace).isNotNull();
        assertThat(afterReplace.grantedWorkspaceIds()).containsExactly(workspaceB.getId());

        var publicRequest = new UpdateLlmModelSharingRequestDTO(ModelVisibility.PUBLIC, null);
        LlmModelDTO afterPublic = webTestClient
                .put()
                .uri("/admin/llm/models/{id}/sharing", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(publicRequest)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(LlmModelDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(afterPublic).isNotNull();
        assertThat(afterPublic.visibility()).isEqualTo(ModelVisibility.PUBLIC);
        assertThat(afterPublic.grantedWorkspaceIds()).isEmpty();
    }

    @Test
    void deletingAModelBoundToAWorkspaceBindingReturns409() {
        LlmConnection connection = seedConnection();
        LlmModelDTO model = createModel(connection.getId(), "bound-model");

        ProviderUser owner = persistUser("delete-guard-owner");
        Workspace workspace =
                createWorkspace("delete-guard-ws", "Delete Guard", "delete-guard-org", AccountType.ORG, owner);
        WorkspaceModelAssignment binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setInstanceModel(llmModelFromRepository(model.id()));
        modelAssignmentRepository.save(binding);

        webTestClient
                .delete()
                .uri("/admin/llm/models/{id}", model.id())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
    }

    @Test
    void aDuplicateUpstreamModelIdOnTheSameConnectionIs409WithAProblemDetail() {
        // The uniqueness this defends is a billing invariant: two catalog rows for one upstream id let
        // LlmUsageRecorder match either, so a NO_CHARGE sibling can silently shadow a PRICED one.
        //
        // The status is asserted because @ResponseStatus(CONFLICT) on the exception cannot deliver it:
        // GlobalControllerAdvice's @ExceptionHandler(Exception.class) already matches, so
        // ExceptionHandlerExceptionResolver wins and ResponseStatusExceptionResolver never runs. Without
        // an explicit handler in ModelControllerAdvice this answers 500 while OpenAPI promises 409.
        LlmConnection connection = seedConnection();
        createModel(connection.getId(), "dup-first");

        webTestClient
                .post()
                .uri("/admin/llm/connections/{connectionId}/models", connection.getId())
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .contentType(MediaType.APPLICATION_JSON)
                // Different slug, SAME upstream model id as "dup-first" — only the upstream-id guard can
                // reject this, so a pass cannot be the slug-conflict handler answering by accident.
                .bodyValue(new CreateLlmModelRequestDTO(
                        "dup-second", "Test Model", "gpt-5", null, null, null, null, null, false, null, null))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(409)
                .jsonPath("$.title")
                .isEqualTo("LLM model upstream id conflict")
                .jsonPath("$.detail")
                .value(detail -> assertThat((String) detail).contains("gpt-5"));
    }

    @Test
    void nonAdminIsForbidden() {
        webTestClient
                .get()
                .uri("/admin/llm/models")
                .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    private Optional<LlmModelDTO> listedModel(Long id) {
        List<LlmModelDTO> models = webTestClient
                .get()
                .uri("/admin/llm/models")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(LlmModelDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(models).stream()
                .filter(m -> m.id().equals(id))
                .findFirst();
    }

    private LlmModel llmModelFromRepository(Long id) {
        return llmModelRepository.findById(id).orElseThrow();
    }
}
