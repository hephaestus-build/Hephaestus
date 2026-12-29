package de.tum.cit.aet.hephaestus.aimodels.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdmittedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A run reaches AI Models' admission through {@link RunModelAdmissionAdapter} and stores the same frozen model that a
 * review stored when it called admission itself.
 */
class RunModelAdmissionAdapterTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 7L;
    private static final long ASSIGNMENT_ID = 5L;
    private static final LlmModelResolver.ConnectionRef REF =
            new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 3L, 11L, WORKSPACE_ID);
    private static final ResolvedLlmModel RESOLVED = new ResolvedLlmModel(
            "https://models.example/v1", "openai-responses", "model-1", 16000, 1000, ReasoningEffort.HIGH, false);
    private static final LlmPriceSnapshot PRICE = new LlmPriceSnapshot(
            UsageFundingSource.WORKSPACE,
            UsagePricingState.PRICED,
            null,
            21L,
            new BigDecimal("2.500000"),
            new BigDecimal("10.000000"),
            null,
            null);
    private static final ModelRoute ROUTE = new ModelRoute(
            WORKSPACE_ID,
            ASSIGNMENT_ID,
            UsageFundingSource.WORKSPACE,
            DataHandlingTier.IN_HOUSE,
            RunModelRoutesAdapter.target(REF));

    /**
     * A review's frozen model as a review stored it before the port: schema 10, no price yet, a pool's session limit
     * beside it.
     */
    private static final String STORED_WITHOUT_PRICE = """
            {"schemaVersion":10,"model":{"apiProtocol":"openai-responses","baseUrl":"https://models.example/v1",\
            "upstreamModelId":"model-1","connectionScope":"WORKSPACE","connectionId":3,"modelId":11,"workspaceId":7,\
            "dataHandlingTier":"IN_HOUSE","reasoningEffort":"HIGH","priceSnapshot":null,"forcedToolChoice":false},\
            "contextWindow":16000,"maxOutputTokens":1000,"timeoutSeconds":600,"reviewSessionLimit":3}""";

    private final JsonMapper mapper = new JsonMapper();

    @Mock
    private WorkspaceModelAssignmentRepository assignments;

    @Mock
    private LlmModelResolver resolver;

    @Mock
    private LlmAdmissionService admission;

    @Mock
    private WorkspaceModelAssignment assignment;

    @Mock
    private LlmConnectionHealth health;

    private RunModelAdmissionAdapter models;

    @BeforeEach
    void setUp() {
        models = new RunModelAdmissionAdapter(assignments, resolver, admission, mapper, health);
    }

    private void assignmentResolves() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(assignment.getTimeoutSeconds()).thenReturn(600);
        when(assignment.getDataHandlingTier()).thenReturn(DataHandlingTier.IN_HOUSE);
        when(resolver.resolve(assignment)).thenReturn(RESOLVED);
        when(resolver.connectionRef(assignment)).thenReturn(REF);
    }

    private JsonNode stored(String json) {
        return mapper.readTree(json);
    }

    @Test
    void shouldFreezeTheSameModelAndPriceThatAReviewFrozeItself() {
        assignmentResolves();
        when(admission.admitIfAvailable(assignment))
                .thenReturn(Optional.of(new AdmittedLlmModel(RESOLVED, REF, PRICE)));

        var frozen = models.freeze(ROUTE).orElseThrow();

        JsonNode before =
                mapper.valueToTree(ConfigSnapshot.from(assignment, resolver).withPriceSnapshot(PRICE));
        assertThat(frozen.json()).isEqualTo(before);
        assertThat(frozen.json().path("schemaVersion").asInt())
                .as("a query selects the frozen models that read accepts")
                .isEqualTo(models.schemaVersion());
        assertThat(frozen.json()
                        .path("model")
                        .path("priceSnapshot")
                        .path("per1mInputUsd")
                        .decimalValue())
                .isEqualByComparingTo("2.5");
        assertThat(frozen.target()).isEqualTo(new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 11L, WORKSPACE_ID));
        assertThat(frozen.protocol()).isEqualTo("openai-responses");
        assertThat(frozen.tier()).isEqualTo(DataHandlingTier.IN_HOUSE);
        assertThat(frozen.timeoutSeconds()).isEqualTo(600);
    }

    @Test
    void shouldAdmitTheRoutesModelForATurnWithTheRatesItsAdmissionFroze() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(assignment.getTimeoutSeconds()).thenReturn(600);
        when(admission.admit(assignment)).thenReturn(new AdmittedLlmModel(RESOLVED, REF, PRICE));

        var admitted = models.admit(ROUTE);

        assertThat(admitted.protocol()).isEqualTo("openai-responses");
        assertThat(admitted.baseUrl()).isEqualTo("https://models.example/v1");
        assertThat(admitted.upstreamModelId()).isEqualTo("model-1");
        assertThat(admitted.contextWindow()).isEqualTo(16000);
        assertThat(admitted.maxOutputTokens()).isEqualTo(1000);
        assertThat(admitted.reasoningEffort()).isEqualTo(ReasoningEffort.HIGH);
        assertThat(admitted.target()).isEqualTo(new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 11L, WORKSPACE_ID));
        assertThat(admitted.funding()).isEqualTo(UsageFundingSource.WORKSPACE);
        assertThat(admitted.timeoutSeconds()).isEqualTo(600);
        assertThat(admitted.price()).isEqualTo(LlmPriceJson.write(PRICE));
        assertThat(models.isPrice(admitted.price())).isTrue();
    }

    @Test
    void shouldChargeAnInstanceModelsAdmissionToTheInstancePurse() {
        var instance = new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 4L, 9L, WORKSPACE_ID);
        var instancePrice = new LlmPriceSnapshot(
                UsageFundingSource.INSTANCE, UsagePricingState.NO_CHARGE, 2L, null, null, null, null, null);
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(admission.admit(assignment)).thenReturn(new AdmittedLlmModel(RESOLVED, instance, instancePrice));

        var admitted = models.admit(ROUTE);

        assertThat(admitted.funding()).isEqualTo(UsageFundingSource.INSTANCE);
        assertThat(admitted.target().scope()).isEqualTo(UsageFundingSource.INSTANCE);
    }

    @Test
    void shouldCostTokensAtTheRatesAnAdmissionFroze() {
        assertThat(models.cost(LlmPriceJson.write(PRICE), 1_000_000, 100_000))
                .hasValueSatisfying(cost -> assertThat(cost).isEqualByComparingTo("3.5"));
        assertThat(models.cost(LlmPriceJson.write(LlmPriceSnapshot.unpricedInstance()), 1, 1))
                .isEmpty();
        assertThat(models.cost(mapper.createObjectNode().put("pricingState", "NOT_A_STATE"), 1, 1))
                .isEmpty();
        assertThat(models.cost(mapper.createObjectNode().put("fundingSource", "WORKSPACE"), 1, 1))
                .as("a price that names no pricing state is not free")
                .isEmpty();
    }

    @Test
    void shouldPauseATargetWhoseConnectionBreakerIsOpen() {
        when(health.isOpen(UsageFundingSource.WORKSPACE, 3L)).thenReturn(true);
        when(health.isOpen(UsageFundingSource.INSTANCE, 4L)).thenReturn(false);

        assertThat(models.isPaused(ROUTE.target())).isTrue();
        assertThat(models.isPaused(new ModelTarget(UsageFundingSource.INSTANCE, 4L, 9L, null)))
                .isFalse();
    }

    @Test
    void shouldRefuseToAdmitAnAssignmentOutsideTheRoutesWorkspace() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> models.admit(ROUTE)).isInstanceOf(LlmModelUnavailableException.class);
        verify(admission, never()).admit(assignment);
    }

    /** The mentor's question about a review's model: a changed model, slot or connection is no longer that model. */
    @Test
    void shouldSayWhetherTheRouteStillResolvesToAFrozenModel() {
        var frozen = stored(STORED_WITHOUT_PRICE);
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(resolver.connectionRef(assignment)).thenReturn(REF);
        when(resolver.resolveIfAvailable(assignment)).thenReturn(RESOLVED);
        assertThat(models.stillResolvesTo(ROUTE, frozen)).isTrue();

        var cloud = new ModelRoute(
                WORKSPACE_ID, ASSIGNMENT_ID, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, ROUTE.target());
        assertThat(models.stillResolvesTo(cloud, frozen))
                .as("another tier slot")
                .isFalse();
        assertThat(models.stillResolvesTo(ROUTE, mapper.createObjectNode()))
                .as("no readable model")
                .isFalse();

        when(resolver.resolveIfAvailable(assignment))
                .thenReturn(new ResolvedLlmModel(
                        "https://models.example/v1",
                        "openai-responses",
                        "model-2",
                        16000,
                        1000,
                        ReasoningEffort.HIGH,
                        false));
        assertThat(models.stillResolvesTo(ROUTE, frozen)).as("another model").isFalse();
        when(resolver.resolveIfAvailable(assignment)).thenReturn(null);
        assertThat(models.stillResolvesTo(ROUTE, frozen)).as("not available").isFalse();
        verify(admission, never()).admitIfAvailable(assignment);
    }

    @Test
    void shouldRefuseToFreezeAnAssignmentThatIsGone() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.empty());

        assertThat(models.freeze(ROUTE)).isEmpty();
        verify(admission, never()).admitIfAvailable(assignment);
    }

    @Test
    void shouldReadmitAnOlderRowWithTheAdmittedPriceWhenItFrozeNone() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(admission.admitIfAvailable(assignment))
                .thenReturn(Optional.of(new AdmittedLlmModel(RESOLVED, REF, PRICE)));
        var older = stored(STORED_WITHOUT_PRICE);

        var readmitted = models.readmit(ROUTE, older).orElseThrow();

        JsonNode before =
                mapper.valueToTree(ConfigSnapshot.fromJson(older, mapper).withPriceSnapshot(PRICE));
        assertThat(readmitted.json()).isEqualTo(before);
        assertThat(older).as("the stored row is not changed").isEqualTo(stored(STORED_WITHOUT_PRICE));
    }

    @Test
    void shouldKeepTheFrozenPriceWhenTheRowFrozeOne() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        var later = new LlmPriceSnapshot(
                UsageFundingSource.WORKSPACE,
                UsagePricingState.PRICED,
                null,
                22L,
                BigDecimal.ONE,
                BigDecimal.TEN,
                null,
                null);
        when(admission.admitIfAvailable(assignment))
                .thenReturn(Optional.of(new AdmittedLlmModel(RESOLVED, REF, later)));
        JsonNode priced = mapper.valueToTree(
                ConfigSnapshot.fromJson(stored(STORED_WITHOUT_PRICE), mapper).withPriceSnapshot(PRICE));

        var readmitted = models.readmit(ROUTE, priced).orElseThrow();

        assertThat(readmitted.json()).isEqualTo(priced);
    }

    @Test
    void shouldRefuseReadmissionWhenTheTierSlotChanged() {
        var cloud = new ModelRoute(
                WORKSPACE_ID, ASSIGNMENT_ID, UsageFundingSource.WORKSPACE, DataHandlingTier.CLOUD, ROUTE.target());

        assertThat(models.readmit(cloud, stored(STORED_WITHOUT_PRICE))).isEmpty();
        verify(admission, never()).admitIfAvailable(assignment);
    }

    @Test
    void shouldRefuseReadmissionWhenTheModelIsUnavailable() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(admission.admitIfAvailable(assignment)).thenReturn(Optional.empty());

        assertThat(models.readmit(ROUTE, stored(STORED_WITHOUT_PRICE))).isEmpty();
    }

    @Test
    void shouldRefuseReadmissionWhenTheRouteResolvesToAnotherModel() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        var other = new ResolvedLlmModel(
                "https://models.example/v1", "openai-responses", "model-2", 16000, 1000, ReasoningEffort.HIGH, false);
        when(admission.admitIfAvailable(assignment)).thenReturn(Optional.of(new AdmittedLlmModel(other, REF, PRICE)));

        assertThat(models.readmit(ROUTE, stored(STORED_WITHOUT_PRICE))).isEmpty();
    }

    @Test
    void shouldReadTheFactsOfAStoredRowAsItIs() {
        var older = stored(STORED_WITHOUT_PRICE);

        var frozen = models.read(older);

        assertThat(frozen.json()).isSameAs(older);
        assertThat(frozen.target()).isEqualTo(new ModelTarget(UsageFundingSource.WORKSPACE, 3L, 11L, WORKSPACE_ID));
        assertThat(frozen.upstreamModelId()).isEqualTo("model-1");
        assertThat(frozen.contextWindow()).isEqualTo(16000);
        assertThat(frozen.maxOutputTokens()).isEqualTo(1000);
        assertThat(frozen.reasoningEffort()).isEqualTo(ReasoningEffort.HIGH);
        assertThat(frozen.forcedToolChoice()).isFalse();
    }

    @Test
    void shouldRefuseAStoredRowOfAnotherSchemaVersion() {
        var older = (ObjectNode) stored(STORED_WITHOUT_PRICE);
        older.put("schemaVersion", 9);

        assertThatThrownBy(() -> models.read(older)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldKeepTheSessionLimitUnderItsStoredKeyWithoutChangingTheCallersJson() {
        var frozen = (ObjectNode) stored(STORED_WITHOUT_PRICE);
        frozen.remove("reviewSessionLimit");
        var unchanged = frozen.deepCopy();

        var limited = models.withSessionLimit(frozen, 4);

        assertThat(frozen).isEqualTo(unchanged);
        assertThat(models.sessionLimit(frozen)).isZero();
        assertThat(limited.path("reviewSessionLimit").intValue()).isEqualTo(4);
        assertThat(models.sessionLimit(limited)).isEqualTo(4);
        assertThat(models.sessionLimit(stored(STORED_WITHOUT_PRICE))).isEqualTo(3);
    }

    @Test
    void shouldPinTheModelThatTheRouteResolvesToNow() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(resolver.resolve(assignment)).thenReturn(RESOLVED);

        assertThat(models.pin(ROUTE))
                .isEqualTo(new ModelPin("openai-responses", "model-1", 16000, 1000, ReasoningEffort.HIGH));
    }

    @Test
    void shouldPinNothingWhenTheRoutesModelIsUnavailable() {
        when(assignments.findByWorkspaceIdAndId(WORKSPACE_ID, ASSIGNMENT_ID)).thenReturn(Optional.of(assignment));
        when(resolver.resolveIfAvailable(assignment)).thenReturn(null);

        assertThat(models.pinIfAvailable(ROUTE)).isEmpty();
    }
}
