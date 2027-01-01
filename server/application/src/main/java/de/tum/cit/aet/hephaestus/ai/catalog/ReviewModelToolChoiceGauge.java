package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.ai.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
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

    private static final Logger log = LoggerFactory.getLogger(ReviewModelToolChoiceGauge.class);

    private final WorkspaceModelAssignmentRepository assignments;
    private final Workspaces activeWorkspaces;
    private final AtomicLong instanceUnknown = new AtomicLong();
    private final AtomicLong instanceUnsupported = new AtomicLong();
    private final AtomicLong workspaceUnknown = new AtomicLong();
    private final AtomicLong workspaceUnsupported = new AtomicLong();

    ReviewModelToolChoiceGauge(
            WorkspaceModelAssignmentRepository assignments, Workspaces activeWorkspaces, MeterRegistry meters) {
        this.assignments = assignments;
        this.activeWorkspaces = activeWorkspaces;
        // Every series exists from the start, so a panel reads 0 rather than no data.
        register(meters, "instance", "unknown", instanceUnknown);
        register(meters, "instance", "unsupported", instanceUnsupported);
        register(meters, "workspace", "unknown", workspaceUnknown);
        register(meters, "workspace", "unsupported", workspaceUnsupported);
    }

    private static void register(MeterRegistry meters, String scope, String state, AtomicLong count) {
        Gauge.builder(AgentMetrics.LLM_REVIEW_MODELS_UNFORCED_TOOL_CHOICE, count, AtomicLong::get)
                .description("Enabled review models that reviews cannot require to call their tool")
                .tag("scope", scope)
                .tag("state", state)
                .register(meters);
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 60, initialDelay = 15, timeUnit = TimeUnit.SECONDS)
    @WorkspaceAgnostic("Counts the review models of every workspace; its series name no workspace and no model")
    public void sample() {
        try {
            List<Long> teams = activeWorkspaces.active().stream()
                    .filter(workspace -> !workspace.personal())
                    .map(WorkspaceFacts::id)
                    .toList();
            List<WorkspaceModelAssignmentRepository.UnforcedModel> instance =
                    assignments.findUnforcedInstanceModels(ModelPurpose.PRACTICE_REVIEW, teams);
            List<WorkspaceModelAssignmentRepository.UnforcedModel> workspace =
                    assignments.findUnforcedWorkspaceModels(ModelPurpose.PRACTICE_REVIEW, teams);
            // Published only after both reads, so no scrape sees half a pass.
            instanceUnknown.set(count(instance, true));
            instanceUnsupported.set(count(instance, false));
            workspaceUnknown.set(count(workspace, true));
            workspaceUnsupported.set(count(workspace, false));
        } catch (RuntimeException e) {
            log.atWarn()
                    .addKeyValue("event.name", "llm.review_models.tool_choice_gauge_failed")
                    .addKeyValue("error.type", e.getClass().getName())
                    .log("Review model tool choice pass failed; the gauge keeps its last values");
        }
    }

    private static long count(List<WorkspaceModelAssignmentRepository.UnforcedModel> models, boolean unknown) {
        return models.stream()
                .filter(model -> LlmModelToolChoiceTests.applies(model.getApiProtocol()))
                .filter(model -> (model.getForcedToolChoice() == null) == unknown)
                .count();
    }
}
