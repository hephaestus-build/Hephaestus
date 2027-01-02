package de.tum.cit.aet.hephaestus.ai.models.config;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link MemberAiRoutingAdapter}'s routing, in the facts a run reads. */
@Service
@RequiredArgsConstructor
public class RunModelRoutesAdapter implements RunModelRoutes {
    private final MemberAiRoutingAdapter routing;
    private final LlmModelResolver models;

    // A route's target reads the assignment's model, so the route is built in the routing read's transaction.
    @Override
    @Transactional(readOnly = true)
    public Optional<ModelRoute> route(long workspaceId, RunModelUse use, @Nullable Long developerId) {
        return routing.binding(workspaceId, purpose(use), developerId)
                .map(assignment -> route(workspaceId, assignment));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ModelRoute> routeForPeople(long workspaceId, RunModelUse use, List<@Nullable Long> people) {
        return routing.bindingForPeople(workspaceId, purpose(use), people)
                .map(assignment -> route(workspaceId, assignment));
    }

    @Override
    public boolean hasReadyModel(long workspaceId, RunModelUse use) {
        return routing.hasReadyModel(workspaceId, purpose(use));
    }

    @Override
    public boolean choiceExcludesEveryReadyModel(long workspaceId, RunModelUse use, List<@Nullable Long> people) {
        return routing.choiceExcludesEveryReadyModel(workspaceId, purpose(use), people);
    }

    @Override
    public boolean allows(long workspaceId, @Nullable Long developerId, ModelTarget model) {
        return routing.allows(workspaceId, developerId, ref(model));
    }

    @Override
    public boolean allowsInReview(long workspaceId, @Nullable Long developerId, ModelTarget model) {
        return routing.allowsInReview(workspaceId, developerId, ref(model));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DataHandlingTier> kindOf(long workspaceId, ModelTarget model) {
        return model.workspaceId() != null && model.workspaceId() == workspaceId
                ? models.dataHandlingTier(ref(model))
                : Optional.empty();
    }

    @Override
    public boolean isSharedWorkModel(long workspaceId, ModelTarget model) {
        return routing.isSharedWorkModel(workspaceId, ref(model));
    }

    // Routing reads only the assignments of workspaceId, so the route names that workspace.
    private ModelRoute route(long workspaceId, WorkspaceModelAssignment assignment) {
        return new ModelRoute(
                workspaceId,
                assignment.getId(),
                assignment.getFundingSource(),
                assignment.getDataHandlingTier(),
                target(models.connectionRef(assignment)));
    }

    static ModelPurpose purpose(RunModelUse use) {
        return switch (use) {
            case PRACTICE_REVIEW -> ModelPurpose.PRACTICE_REVIEW;
            case CONVERSATION -> ModelPurpose.CONVERSATION;
        };
    }

    public static ModelTarget target(LlmModelResolver.ConnectionRef ref) {
        return new ModelTarget(ref.scope(), ref.connectionId(), ref.modelId(), ref.workspaceId());
    }

    static LlmModelResolver.ConnectionRef ref(ModelTarget target) {
        return new LlmModelResolver.ConnectionRef(
                target.scope(), target.connectionId(), target.modelId(), target.workspaceId());
    }
}
