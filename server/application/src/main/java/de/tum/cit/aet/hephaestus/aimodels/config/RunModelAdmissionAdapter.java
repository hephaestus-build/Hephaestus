package de.tum.cit.aet.hephaestus.aimodels.config;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModelCheck;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** {@link LlmAdmissionService} and {@link ConfigSnapshot} for a run that holds a route and the JSON it froze. */
@Service
@RequiredArgsConstructor
class RunModelAdmissionAdapter implements RunModelAdmission, RunModelStarts, FrozenRunModelCheck {
    /** Where a review's claim keeps its call pool's session limit, beside the frozen model. */
    static final String SESSION_LIMIT = "reviewSessionLimit";

    private final WorkspaceModelAssignmentRepository assignments;
    private final LlmModelResolver resolver;
    private final LlmAdmissionService admission;
    private final ObjectMapper mapper;
    private final LlmConnectionHealth health;

    // The assignment admission locks is the one the route named, read in the route's workspace.
    @Override
    @Transactional
    public AdmittedRunModel admit(ModelRoute route) {
        var assignment = assignment(route).orElseThrow(RunModelAdmissionAdapter::unavailable);
        var admitted = admission.admit(assignment);
        var resolved = admitted.resolved();
        return new AdmittedRunModel(
                resolved.apiProtocol(),
                resolved.baseUrl(),
                resolved.upstreamModelId(),
                resolved.contextWindow(),
                resolved.maxOutputTokens(),
                resolved.reasoningEffort(),
                RunModelRoutesAdapter.target(admitted.connection()),
                admitted.price().fundingSource(),
                LlmPriceJson.write(admitted.price()),
                assignment.getTimeoutSeconds());
    }

    @Override
    public boolean isPaused(ModelTarget target) {
        return health.isOpen(target.scope(), target.connectionId());
    }

    @Override
    public boolean isPrice(@Nullable JsonNode price) {
        return LlmPriceJson.isPrice(price);
    }

    @Override
    public Optional<BigDecimal> cost(JsonNode price, long inputTokens, long outputTokens) {
        return LlmPriceJson.read(price).flatMap(read -> read.reservation(inputTokens, outputTokens));
    }

    // Resolves the assignment before admission locks it, and prices it under that lock, as a review's enqueue did.
    @Override
    @Transactional
    public FrozenRunModel freeze(ModelRoute route) {
        var assignment = assignment(route).orElseThrow(RunModelAdmissionAdapter::unavailable);
        var snapshot = ConfigSnapshot.from(assignment, resolver);
        return frozen(snapshot.withPriceSnapshot(admission.admit(assignment).price()));
    }

    @Override
    @Transactional
    public Optional<FrozenRunModel> freezeIfAvailable(ModelRoute route) {
        return assignment(route)
                .flatMap(assignment -> admission
                        .admitIfAvailable(assignment)
                        .map(admitted ->
                                frozen(ConfigSnapshot.from(assignment, admitted.resolved(), admitted.connection())
                                        .withPriceSnapshot(admitted.price()))));
    }

    // Not transactional: a refusal must leave the caller's transaction usable. admitIfAvailable keeps its own.
    @Override
    public Optional<FrozenRunModel> readmit(ModelRoute route, JsonNode frozen) {
        ConfigSnapshot submitted = ConfigSnapshot.fromJson(frozen, mapper);
        if (!inTier(submitted, route)) return Optional.empty();
        return assignment(route)
                .flatMap(admission::admitIfAvailable)
                .filter(admitted -> submitted.model().isAdmittedAs(admitted))
                .map(admitted -> frozen(submitted.withPriceSnapshot(
                        submitted.model().priceSnapshot() == null
                                ? admitted.price()
                                : submitted.model().priceSnapshot())));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean stillResolvesTo(ModelRoute route, JsonNode frozen) {
        ConfigSnapshot submitted;
        try {
            submitted = ConfigSnapshot.fromJson(frozen, mapper);
        } catch (IllegalArgumentException | IllegalStateException | JacksonException unreadable) {
            return false;
        }
        return inTier(submitted, route)
                && assignment(route)
                        .filter(assignment -> {
                            var resolved = resolver.resolveIfAvailable(assignment);
                            return resolved != null
                                    && submitted.model().isResolvedAs(resolver.connectionRef(assignment), resolved);
                        })
                        .isPresent();
    }

    private static boolean inTier(ConfigSnapshot submitted, ModelRoute route) {
        return Objects.requireNonNullElse(submitted.model().dataHandlingTier(), DataHandlingTier.UNDECLARED)
                == route.tier();
    }

    @Override
    public FrozenRunModel read(JsonNode frozen) {
        return facts(frozen, ConfigSnapshot.fromJson(frozen, mapper));
    }

    @Override
    public int schemaVersion() {
        return ConfigSnapshot.SCHEMA_VERSION;
    }

    @Override
    public JsonNode withSessionLimit(JsonNode frozen, int sessionLimit) {
        if (!(frozen instanceof ObjectNode object))
            throw new IllegalArgumentException("A frozen model is a JSON object");
        return object.deepCopy().put(SESSION_LIMIT, sessionLimit);
    }

    @Override
    public int sessionLimit(JsonNode frozen) {
        return frozen.path(SESSION_LIMIT).asInt(0);
    }

    @Override
    @Transactional(readOnly = true)
    public ModelPin pin(ModelRoute route) {
        var assignment = assignment(route).orElseThrow(RunModelAdmissionAdapter::unavailable);
        return pinOf(resolver.resolve(assignment));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ModelPin> pinIfAvailable(ModelRoute route) {
        return assignment(route)
                .flatMap(assignment -> Optional.ofNullable(resolver.resolveIfAvailable(assignment)))
                .map(RunModelAdmissionAdapter::pinOf);
    }

    private Optional<WorkspaceModelAssignment> assignment(ModelRoute route) {
        return assignments.findByWorkspaceIdAndId(route.workspaceId(), route.assignmentId());
    }

    private FrozenRunModel frozen(ConfigSnapshot snapshot) {
        return facts(mapper.valueToTree(snapshot), snapshot);
    }

    private static FrozenRunModel facts(JsonNode json, ConfigSnapshot snapshot) {
        var model = snapshot.model();
        return new FrozenRunModel(
                json,
                RunModelRoutesAdapter.target(model.connectionRef()),
                model.dataHandlingTier(),
                model.apiProtocol().wire(),
                model.upstreamModelId(),
                snapshot.contextWindow(),
                snapshot.maxOutputTokens(),
                model.reasoningEffort(),
                model.forcedToolChoice(),
                snapshot.timeoutSeconds());
    }

    private static ModelPin pinOf(ResolvedLlmModel model) {
        return new ModelPin(
                model.apiProtocol(),
                model.upstreamModelId(),
                model.contextWindow(),
                model.maxOutputTokens(),
                model.reasoningEffort());
    }

    private static LlmModelUnavailableException unavailable() {
        return new LlmModelUnavailableException("The configured model is not available");
    }
}
