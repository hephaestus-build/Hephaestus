package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** A worker reads an action under its stored owner, in the transaction that took the lease or ends the action. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class ActionScope {
    private final AgentActionRepository actions;
    private final OwnerScope owners;
    private final ActorPlaces places;
    private final EntityManager entities;

    /**
     * An account can own both workspace actions and installation email. Each step uses direct statements. It gets the
     * workspace, or null for the actions of none: a statement that reads by a range names it, see {@link
     * AgentActionRepository#OF_OWNER}.
     */
    void each(Consumer<@Nullable Long> step) {
        entities.flush();
        places.inOwnWorkspaces(step::accept);
        places.inNoWorkspace(() -> step.accept(null));
    }

    void keep(long workspace) {
        owners.keepWorkspaceJob(workspace);
    }

    <T> Optional<T> forAction(UUID id, Supplier<Optional<T>> read) {
        return actions.place(id).flatMap(place -> in(place.getWorkspaceId(), read));
    }

    <T> T in(@Nullable Long workspace, Supplier<T> read) {
        var result = new ArrayList<T>(1);
        entities.flush();
        Runnable step = () -> {
            result.add(read.get());
            entities.flush();
        };
        if (workspace == null) places.inNoWorkspace(step);
        else owners.inWorkspaceJob(workspace, step);
        return result.getFirst();
    }
}
