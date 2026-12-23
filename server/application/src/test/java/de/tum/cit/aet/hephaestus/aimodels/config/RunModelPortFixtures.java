package de.tum.cit.aet.hephaestus.aimodels.config;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelPin;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionHealth;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The Agent Runs model ports over AI Models' own parts, for tests of the runs that read them.
 * {@link #keepingFrozenModels} replaces the claim's former test-only path without admission: its readmission keeps the
 * frozen model only when the route's tier slot matches, and every other method delegates. No test of a readmission
 * refusal uses it; {@code RunModelAdmissionAdapterTest} proves the real readmission.
 */
public final class RunModelPortFixtures {
    private RunModelPortFixtures() {}

    /** AI Models' reading of frozen models over {@code mapper}, for a test that only reads them. */
    public static RunModelAdmission frozenModels(ObjectMapper mapper) {
        return new RunModelAdmissionAdapter(
                mock(WorkspaceModelAssignmentRepository.class),
                mock(LlmModelResolver.class),
                mock(LlmAdmissionService.class),
                mapper,
                mock(LlmConnectionHealth.class));
    }

    /** The routes that {@code routing} decides, as the running application answers them. */
    public static RunModelRoutes routes(MemberAiRoutingAdapter routing, LlmModelResolver models) {
        return new RunModelRoutesAdapter(routing, models);
    }

    /** The route of a saved assignment of {@code workspaceId}, as {@link RunModelRoutes} answers it. */
    public static ModelRoute route(long workspaceId, WorkspaceModelAssignment assignment, LlmModelResolver models) {
        return new ModelRoute(
                workspaceId,
                Objects.requireNonNull(assignment.getId()),
                assignment.getFundingSource(),
                assignment.getDataHandlingTier(),
                RunModelRoutesAdapter.target(models.connectionRef(assignment)));
    }

    /** {@code admission}, except that a readmission keeps the frozen model and its price when the tier slot matches. */
    public static RunModelAdmission keepingFrozenModels(RunModelAdmission admission) {
        return new RunModelAdmission() {
            @Override
            public FrozenRunModel freeze(ModelRoute route) {
                return admission.freeze(route);
            }

            @Override
            public Optional<FrozenRunModel> readmit(ModelRoute route, JsonNode frozen) {
                var model = admission.read(frozen);
                return Objects.requireNonNullElse(model.tier(), DataHandlingTier.UNDECLARED) == route.tier()
                        ? Optional.of(model)
                        : Optional.empty();
            }

            @Override
            public FrozenRunModel read(JsonNode frozen) {
                return admission.read(frozen);
            }

            @Override
            public int schemaVersion() {
                return admission.schemaVersion();
            }

            @Override
            public JsonNode withSessionLimit(JsonNode frozen, int sessionLimit) {
                return admission.withSessionLimit(frozen, sessionLimit);
            }

            @Override
            public int sessionLimit(JsonNode frozen) {
                return admission.sessionLimit(frozen);
            }

            @Override
            public ModelPin pin(ModelRoute route) {
                return admission.pin(route);
            }

            @Override
            public boolean stillResolvesTo(ModelRoute route, JsonNode frozen) {
                return admission.stillResolvesTo(route, frozen);
            }

            @Override
            public Optional<ModelPin> pinIfAvailable(ModelRoute route) {
                return admission.pinIfAvailable(route);
            }
        };
    }
}
