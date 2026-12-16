package de.tum.cit.aet.hephaestus.conversation;

import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ConversationTurnContextStore {
    private final ConversationTurnService turns;
    private final ConversationBasis basis;
    private final ObjectProvider<SlackGrant> slackGrants;

    /** Only the Slack integration can verify the direct message that a request came from. */
    public interface SlackGrant {
        boolean allowsPersonalContext(long workspaceId, long accountId, String requestId);
    }

    public boolean allowsPersonalContext(ConversationTurn turn) {
        if (turn.getSurface() != ConversationTurn.Surface.SLACK) return true;
        var grant = slackGrants.getIfAvailable();
        return grant != null
                && grant.allowsPersonalContext(turn.getWorkspaceId(), turn.getAccountId(), turn.getRequestId());
    }

    public ConversationTurn require(long workspaceId, UUID turnId) {
        return turns.require(workspaceId, turnId);
    }

    /** Whether the turn reads the entries of every surface ({@link ConversationTurn.Surface#readsEverySurface}). */
    public boolean readsEverySurface(long workspaceId, UUID turnId) {
        return turns.require(workspaceId, turnId).getSurface().readsEverySurface();
    }

    /**
     * Binds the documents archive's sources in the handoff that releases it ({@link ConversationBasis#bindSources}).
     *
     * @return whether every source still holds its words
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean bindSources(long workspaceId, UUID turnId, Collection<ConversationBasis.Source> sources) {
        return basis.bindSources(workspaceId, turnId, sources);
    }

    /** Binds the sources of a fetched document in the handoff that answers it ({@link ConversationBasis#bindFetch}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindFetch(long workspaceId, UUID turnId, BasisSourceEdge.SourceKind kind, Collection<Long> sourceIds) {
        basis.bindFetch(workspaceId, turnId, kind, sourceIds);
    }

    /** Binds a loaded source at its revision in the load's last handoff ({@link ConversationBasis#bindLoad}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindLoad(
            long workspaceId, UUID turnId, BasisSourceEdge.SourceKind kind, long sourceId, String revision) {
        basis.bindLoad(workspaceId, turnId, kind, sourceId, revision);
    }
}
