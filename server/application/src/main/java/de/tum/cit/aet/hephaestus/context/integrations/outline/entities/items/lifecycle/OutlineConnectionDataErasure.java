package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineMembershipRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Erases the mirrored Outline documents and the collection registrations when the workspace's Outline connection ends. */
@Slf4j
@Component
@RequiredArgsConstructor
class OutlineConnectionDataErasure implements ConnectionDataErasure {
    private final OutlineDocumentErasure documents;
    private final OutlineCollectionRepository collections;
    private final ConversationContextLocks context;
    private final OutlineMembershipRepository memberships;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.OUTLINE.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.DOCUMENTS, Erased.COLLECTIONS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    /**
     * The registrations before the documents, as a mirror write shares one before it writes a document. Both before the
     * fence, as a collection removal holds them while it waits for the fence.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        collections.findLockedByWorkspaceIdAndConnectionIdOrderByIdAsc(ref.workspaceId(), ref.connectionId());
        documents.lockConnection(ref.workspaceId(), ref.connectionId());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        memberships.deleteConnection(ref.workspaceId(), ref.connectionId());
        long erased = documents.eraseConnection(ref.workspaceId(), ref.connectionId());
        long registrations = collections.deleteByWorkspaceIdAndConnectionId(ref.workspaceId(), ref.connectionId());
        if (erased > 0 || registrations > 0) {
            log.info(
                    "outline.audit: disconnect erase — actor={} erased {} mirrored document(s) and {} collection registration(s) for workspace={}",
                    SecurityUtils.getCurrentAccountId()
                            .map(id -> "account " + id)
                            .orElse("system"),
                    erased,
                    registrations,
                    ref.workspaceId());
        }
        return ErasureProgress.DONE;
    }
}
