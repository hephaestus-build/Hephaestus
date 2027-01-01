package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Erases, in the purge of a workspace, the provider namespace that a person erasure left for that purge (#6172). It
 * runs after the connections are disconnected and flushes them first, so no managed connection writes its old name
 * back over the erased one. It takes no lock of a person erasure request.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ErasedNamespacePurgeContributor implements WorkspacePurgeContributor {
    /** After the connections' own purge (-300), which disconnects them. */
    static final int PURGE_ORDER = -290;

    private final ErasedNamespaces namespaces;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        Objects.requireNonNull(entityManager).flush();
        namespaces.erasePending(workspaceId);
    }

    @Override
    public int getOrder() {
        return PURGE_ORDER;
    }
}
