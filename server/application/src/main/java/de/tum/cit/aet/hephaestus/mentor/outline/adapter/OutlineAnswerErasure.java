package de.tum.cit.aet.hephaestus.mentor.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.adapter.ConversationSourceErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure.Reason;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases what Hephaestus wrote from the documents of an Outline connection that ended, before Work deletes the
 * documents. The Mentor stored which documents each attempt read, so it does not ask Work for them.
 *
 * <p>Nothing can read a document after this commits and before Work deletes it. The end of the connection revoked every
 * conversation sandbox of the workspace, a later one is given no Outline document, and the workspace cannot connect
 * Outline again until the erasure is complete. A purge and a restore keep the context fence from this step until they
 * commit, so no turn is given a document there either.
 */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews: the reviews come before the conversation rows.
@RequiredArgsConstructor
class OutlineAnswerErasure implements ConnectionDataErasure {
    private final ConversationBasis basis;
    private final ConversationSourceErasure answers;
    private final ConversationContextLocks context;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.OUTLINE.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.DERIVED;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.ANSWERS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        long workspaceId = ref.workspaceId();
        context.requireExcluded(workspaceId);
        var read = basis.sourceIds(workspaceId, SourceKind.OUTLINE_DOCUMENT);
        answers.erase(workspaceId, DocumentEvents.DOCUMENT, read, Reason.REMOVED_HERE);
        return ErasureProgress.DONE;
    }
}
