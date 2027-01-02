package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import jakarta.persistence.EntityManager;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** A row belongs to one workspace or to the installation. An absent binding means neither. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class InboxOwners {
    private final OwnerScope owners;
    private final ActorPlaces places;
    private final Workspaces workspaces;
    private final TransactionTemplate transactions;
    private final EntityManager entities;

    static ScopedValue.Carrier scope(@Nullable Long workspace) {
        return workspace == null ? OrganizationJobs.noWorkspace() : OrganizationJobs.workspace(workspace);
    }

    /** Keep the delivery locks while the receiver stores each copy, and the claim lock until the payload is read. */
    <T> T inTransaction(@Nullable Long workspace, Supplier<T> action) {
        var result = new AtomicReference<T>();
        entities.flush();
        Runnable visit = () -> {
            result.set(action.get());
            entities.flush();
        };
        if (workspace == null) places.inNoWorkspace(visit);
        else owners.inWorkspaceJob(workspace, visit);
        return Objects.requireNonNull(result.get());
    }

    /** A lock or a failed deletion in one workspace must not postpone the others. */
    void retain(Runnable action) {
        RuntimeException failure = null;
        for (long workspace : workspaces.idsOfOrganization()) {
            try {
                scope(workspace).run(() -> transactions.executeWithoutResult(status -> action.run()));
            } catch (RuntimeException error) {
                if (failure == null) failure = error;
                else if (!error.equals(failure)) failure.addSuppressed(error);
            }
        }
        try {
            scope(null).run(() -> transactions.executeWithoutResult(status -> action.run()));
        } catch (RuntimeException error) {
            if (failure == null) throw error;
            if (!error.equals(failure)) failure.addSuppressed(error);
        }
        if (failure != null) throw failure;
    }
}
