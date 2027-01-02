package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** A change belongs to one workspace or to the installation. Both require an explicit binding. */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ConfigAuditScopes {
    private final ActorPlaces places;
    private final OwnerScope owners;
    private final EntityManager entities;

    void write(@Nullable Long workspace, Runnable change) {
        if (workspace != null) {
            owners.inWorkspaceJob(workspace, change);
            return;
        }
        entities.flush();
        places.inNoWorkspace(() -> {
            change.run();
            entities.flush();
        });
    }

    void visitForAdmin(@Nullable Long workspace, Consumer<@Nullable Long> read) {
        if (workspace == null) visit(read);
        else if (workspace > 0) places.inOwnWorkspaces(List.of(workspace), read::accept);
    }

    /** Visit the current organization only. The caller has already selected it for the account or admin. */
    void visit(Consumer<@Nullable Long> read) {
        places.inOwnWorkspaces(read::accept);
        places.inNoWorkspace(() -> read.accept(null));
    }
}
