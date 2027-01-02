package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import io.micrometer.core.instrument.Tags;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The enabled models that practice reviews and the mentor run on and that reviews cannot require to call their tool
 * ({@link #METRIC}). Such a review lets the model decide when to call its
 * tool, which is less reliable. A model that stays untested for an hour fires HephaestusReviewModelsUntested. A model on
 * the Messages API always lets the model decide, so it is not counted. A failed pass keeps the last values.
 */
@Component
@ConditionalOnServerRole
public class ReviewModelToolChoiceGauge {
    private static final String METRIC = "llm.review.models.unforced.tool.choice";

    private final WorkspaceModelAssignmentRepository assignments;
    private final Workspaces activeWorkspaces;
    private final ModelWorkspaces modelWorkspaces;

    /** @param instance whether the instance provides the model */
    private record UnforcedModel(boolean instance, long id, boolean unknown) {}

    ReviewModelToolChoiceGauge(
            WorkspaceModelAssignmentRepository assignments,
            Workspaces activeWorkspaces,
            ModelWorkspaces modelWorkspaces,
            StoredGauges gauges) {
        this.modelWorkspaces = modelWorkspaces;
        this.assignments = assignments;
        this.activeWorkspaces = activeWorkspaces;
        var models = gauges.rows(METRIC, this::unforced);
        for (boolean instance : new boolean[] {true, false}) {
            for (boolean unknown : new boolean[] {true, false}) {
                models.gauge(
                        METRIC,
                        "Enabled review models that reviews cannot require to call their tool",
                        Tags.of(
                                "scope",
                                instance ? "instance" : "workspace",
                                "state",
                                unknown ? "unknown" : "unsupported"),
                        all -> all.stream()
                                .filter(model -> model.instance() == instance && model.unknown() == unknown)
                                .count());
            }
        }
    }

    private List<UnforcedModel> unforced() {
        // The active team workspaces are those whose models the start pass tests. Several can use one shared model.
        Set<Long> teams = activeWorkspaces.active().stream()
                .filter(workspace -> !workspace.personal())
                .map(WorkspaceFacts::id)
                .collect(Collectors.toSet());
        return modelWorkspaces
                .collect(workspaceId -> teams.contains(workspaceId) ? unforced(workspaceId) : List.<UnforcedModel>of())
                .stream()
                .distinct()
                .toList();
    }

    private List<UnforcedModel> unforced(long workspaceId) {
        var purpose = ModelPurpose.PRACTICE_REVIEW;
        return Stream.concat(
                        unforced(true, assignments.findUnforcedInstanceModels(purpose, workspaceId)),
                        unforced(false, assignments.findUnforcedWorkspaceModels(purpose, workspaceId)))
                .toList();
    }

    private static Stream<UnforcedModel> unforced(
            boolean instance, List<WorkspaceModelAssignmentRepository.UnforcedModel> models) {
        return models.stream()
                .map(model -> new UnforcedModel(instance, model.getId(), model.getForcedToolChoice() == null));
    }
}
