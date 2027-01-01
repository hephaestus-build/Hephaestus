package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.usage.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The enabled models that practice reviews and the mentor run on and that reviews cannot require to call their tool
 * ({@link AgentMetrics#LLM_REVIEW_MODELS_UNFORCED_TOOL_CHOICE}). Such a review lets the model decide when to call its
 * tool, which is less reliable. A model that stays untested for an hour fires HephaestusReviewModelsUntested. A model on
 * the Messages API always lets the model decide, so it is not counted. A failed pass keeps the last values.
 */
@Component
@ConditionalOnServerRole
public class ReviewModelToolChoiceGauge {

    private final WorkspaceModelAssignmentRepository assignments;
    private final Workspaces activeWorkspaces;

    /** @param instance whether the instance provides the model */
    private record UnforcedModel(boolean instance, boolean unknown) {}

    ReviewModelToolChoiceGauge(
            WorkspaceModelAssignmentRepository assignments, Workspaces activeWorkspaces, StoredGauges gauges) {
        this.assignments = assignments;
        this.activeWorkspaces = activeWorkspaces;
        var models = gauges.rows(AgentMetrics.LLM_REVIEW_MODELS_UNFORCED_TOOL_CHOICE, this::unforced);
        for (boolean instance : new boolean[] {true, false}) {
            for (boolean unknown : new boolean[] {true, false}) {
                models.gauge(
                        AgentMetrics.LLM_REVIEW_MODELS_UNFORCED_TOOL_CHOICE,
                        "Enabled review models that reviews cannot require to call their tool",
                        Tags.of(
                                "scope",
                                instance ? "instance" : "workspace",
                                "state",
                                unknown ? "unknown" : "unsupported"),
                        all -> all.stream()
                                .filter(new UnforcedModel(instance, unknown)::equals)
                                .count());
            }
        }
    }

    private List<UnforcedModel> unforced() {
        List<Long> teams = activeWorkspaces.active().stream()
                .filter(workspace -> !workspace.personal())
                .map(WorkspaceFacts::id)
                .toList();
        return Stream.concat(
                        unforced(true, assignments.findUnforcedInstanceModels(ModelPurpose.PRACTICE_REVIEW, teams)),
                        unforced(false, assignments.findUnforcedWorkspaceModels(ModelPurpose.PRACTICE_REVIEW, teams)))
                .toList();
    }

    private static Stream<UnforcedModel> unforced(
            boolean instance, List<WorkspaceModelAssignmentRepository.UnforcedModel> models) {
        return models.stream()
                .filter(model -> LlmModelToolChoiceTests.applies(model.getApiProtocol()))
                .map(model -> new UnforcedModel(instance, model.getForcedToolChoice() == null));
    }
}
