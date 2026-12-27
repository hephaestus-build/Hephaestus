package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
public class ConversationTurnContextStore {
    private final ConversationTurnService turns;
    private final ConversationBasis basis;
    private final ConversationRepository conversations;
    private final PersonalContextGrant personalContextGrant;
    private final RecordedScmWork work;

    /** Checks whether the person granted this turn's audience access to personal context. */
    public interface PersonalContextGrant {
        boolean allowsPersonalContext(
                long workspaceId, long accountId, String requestId, ConversationAudience audience);
    }

    @Transactional
    public boolean hasPersonalContextGrant(long workspaceId, UUID turnId) {
        var turn = turns.require(workspaceId, turnId);
        long accountId = turn.getAccountId();
        return conversations
                .findMainAudience(workspaceId, accountId)
                .map(audience -> personalContextGrant.allowsPersonalContext(
                        workspaceId, accountId, turn.getRequestId(), audience))
                .orElse(false);
    }

    public @Nullable JsonNode admission(long workspaceId, UUID turnId) {
        return turns.require(workspaceId, turnId).getAdmission();
    }

    /** Whether the turn reads the entries of every surface ({@link ConversationTurn.Surface#readsEverySurface}). */
    public boolean readsEverySurface(long workspaceId, UUID turnId) {
        return turns.require(workspaceId, turnId).getSurface().readsEverySurface();
    }

    /** Who has a role on each of these issues and pull requests now ({@link RecordedScmWork#peopleOn}). */
    public Map<Long, Set<Long>> peopleOn(Collection<Long> itemIds) {
        return work.peopleOn(itemIds);
    }

    /** Those of them that can get another person later ({@link RecordedScmWork#withUnlinkedAuthors}). */
    public Set<Long> withUnlinkedAuthors(Collection<Long> itemIds) {
        return work.withUnlinkedAuthors(itemIds);
    }

    /**
     * Binds the prepared context's sources in the handoff that releases it ({@link ConversationBasis#bindSources}).
     *
     * @return whether every source still holds its words
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean bindSources(long workspaceId, UUID turnId, Collection<ConversationBasis.Source> sources) {
        return basis.bindSources(workspaceId, turnId, sources);
    }

    /** Binds the sources of a fetched document in the handoff that answers it ({@link ConversationBasis#bindFetch}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindFetch(long workspaceId, UUID turnId, Collection<ConversationBasis.Source> sources) {
        basis.bindFetch(workspaceId, turnId, sources);
    }

    /** Binds a loaded source at its revision in the load's last handoff ({@link ConversationBasis#bindLoad}). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindLoad(long workspaceId, UUID turnId, SourceKind kind, long sourceId, String revision) {
        basis.bindLoad(workspaceId, turnId, kind, sourceId, revision);
    }
}
