package de.tum.cit.aet.hephaestus.workflows.config;

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workflows.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.workflows.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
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

    /**
     * The model of a person's frozen route, read again: empty when the model or its connection is disabled or gone, or
     * the model moved to another connection. The dispatch grant decides the rest under its locks.
     */
    @Transactional(readOnly = true)
    public Optional<Routed> readPersonal(PersonalRoute route) {
        return Optional.ofNullable(models.resolveInstance(route.modelId(), route.connectionId()))
                .map(model -> new Routed(
                        new LlmModelResolver.ConnectionRef(
                                UsageFundingSource.INSTANCE, route.connectionId(), route.modelId(), null),
                        model));
    }
}
