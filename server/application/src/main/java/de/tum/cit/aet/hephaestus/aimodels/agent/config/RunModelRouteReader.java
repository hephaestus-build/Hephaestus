package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads a run's route again for a call that the server makes itself. */
@Service
@RequiredArgsConstructor
public class RunModelRouteReader {
    private final WorkspaceModelAssignmentRepository assignments;
    private final LlmModelResolver models;

    /** The model of a route, read again: its connection and the live settings that a call needs. */
    public record Routed(LlmModelResolver.ConnectionRef ref, ResolvedLlmModel model) {}

    /** The route's model now, or empty when its assignment is gone, names another model, or the model is not available. */
    @Transactional(readOnly = true)
    public Optional<Routed> read(ModelRoute route) {
        return assignments
                .findByWorkspaceIdAndId(route.workspaceId(), route.assignmentId())
                .flatMap(assignment -> {
                    var ref = models.connectionRef(assignment);
                    if (!RunModelRoutesAdapter.target(ref).equals(route.target())) return Optional.empty();
                    return Optional.ofNullable(models.resolveIfAvailable(assignment))
                            .map(model -> new Routed(ref, model));
                });
    }
}
