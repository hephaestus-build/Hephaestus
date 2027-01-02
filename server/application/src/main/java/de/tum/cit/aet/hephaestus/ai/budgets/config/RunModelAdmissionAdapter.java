package de.tum.cit.aet.hephaestus.ai.budgets.config;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.ai.models.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.config.RunModelRoutesAdapter;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.ai.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** {@link LlmAdmissionService} and {@link ConfigSnapshot} for a run that holds a route and the JSON it froze. */
@Service
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class RunModelAdmissionAdapter implements RunModelAdmission, RunModelStarts {
    private final WorkspaceModelAssignmentRepository assignments;
    private final LlmModelResolver resolver;
    private final LlmAdmissionService admission;
    private final ObjectMapper mapper;
    private final OwnerScope owners;

    // The assignment admission locks is the one the route named, read in the route's workspace.
    @Override
    @Transactional
    public AdmittedRunModel admit(ModelRoute route) {
        owners.keepWorkspaceJob(route.workspaceId());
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
    public boolean isPrice(@Nullable JsonNode price) {
        return LlmPriceJson.isPrice(price);
    }

    @Override
    public Optional<BigDecimal> cost(JsonNode price, long inputTokens, long outputTokens) {
        return LlmPriceJson.read(price).flatMap(read -> read.reservation(inputTokens, outputTokens));
    }

    @Override
    @Transactional
    public Optional<FrozenRunModel> freeze(ModelRoute route) {
        owners.keepWorkspaceJob(route.workspaceId());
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
    @Transactional(readOnly = true)
    public ModelPin pin(ModelRoute route) {
        owners.keepWorkspaceJob(route.workspaceId());
        var assignment = assignment(route).orElseThrow(RunModelAdmissionAdapter::unavailable);
        return pinOf(resolver.resolve(assignment));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ModelPin> pinIfAvailable(ModelRoute route) {
        owners.keepWorkspaceJob(route.workspaceId());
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
                snapshot.imageTokens(),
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
