package de.tum.cit.aet.hephaestus.mentoring.integrations.outline.adapter;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.conversation.adapter.ConversationSourceErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Remove answers from the original imports before the mirror owner deletes the source rows. */
@Component
@ConditionalOnServerRole
@Order(2) // After Reviews: the reviews come before the conversation rows.
@RequiredArgsConstructor
class OutlineAnswerErasure implements ConnectionDataErasure {
    private final ConversationSourceErasure answers;
    private final ConversationContextLocks context;

    @Override
    public boolean covers(IntegrationKind kind) {
        return kind.family() == IntegrationFamily.DOCUMENTATION;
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
        answers.disconnected(ref);
        return ErasureProgress.DONE;
    }
}
