package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The steps of the instance on the AI settings of workspaces. Each step binds its workspace. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class ModelWorkspaces {
    private final LlmModelWorkspaceGrantRepository grants;
    private final ActorPlaces places;
    private final EntityManager entities;

    /** What {@code read} finds in each workspace of the organization that has AI settings or a model grant. */
    @Transactional
    public <T> List<T> collect(LongFunction<List<T>> read) {
        var found = new ArrayList<T>();
        visitEach(grants.findWorkspacesWithModels(), workspaceId -> found.addAll(read.apply(workspaceId)));
        return found;
    }

    /** Each write needs the binding of its own workspace, so the entities are flushed around every visit. */
    @Transactional
    public void visit(Collection<Long> workspaceIds, LongConsumer step) {
        visitEach(workspaceIds, step);
    }

    private void visitEach(Collection<Long> workspaceIds, LongConsumer step) {
        entities.flush();
        places.inOwnWorkspaces(workspaceIds, workspaceId -> {
            step.accept(workspaceId);
            entities.flush();
        });
    }
}
