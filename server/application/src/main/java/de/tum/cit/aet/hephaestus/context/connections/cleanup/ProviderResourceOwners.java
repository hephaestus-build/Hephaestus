package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationView.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import jakarta.persistence.EntityManager;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.LongConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The connections that own a removal. They can be in several workspaces of the organization, and each row is open only
 * to its own workspace, so every step here binds that workspace and gives the caller its binding back.
 */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ProviderResourceOwners {
    private final ProviderResourceOperationOwnerRepository references;
    private final ActorPlaces places;
    private final EntityManager entities;

    List<Owner> of(Collection<UUID> operations) {
        return references.readOwners(operations.toArray(UUID[]::new));
    }

    /** One step in each of these workspaces. Each write needs the workspace of its own row, so none waits for a later step. */
    void in(Collection<Long> workspaces, LongConsumer step) {
        entities.flush();
        places.inOwnWorkspaces(workspaces.stream().distinct().sorted().toList(), workspace -> {
            step.accept(workspace);
            entities.flush();
        });
    }

    void delete(UUID operation) {
        in(
                of(List.of(operation)).stream().map(Owner::workspaceId).toList(),
                workspace -> references.deleteAll(references.findByWorkspaceIdAndOperationId(workspace, operation)));
    }
}
