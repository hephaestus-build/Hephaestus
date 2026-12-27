package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads conversation links for feedback already selected for its developer, and which of it passes the delivery policy
 * now. The read of the links binds the developer to the caller's transaction, so a transaction bound to another owner is
 * refused, and a caller that reads for several developers reads each in its own transaction.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class FeedbackConversationHistory {
    private final FeedbackQueryRepository queries;
    private final OwnerScope owners;
    private final FeedbackGate gate;

    @Transactional(readOnly = true)
    public List<FeedbackQueryRepository.FeedbackThread> threads(long workspaceId, List<Feedback> ownFeedback) {
        long developer = ownFeedback.getFirst().getDeveloperId();
        if (ownFeedback.stream().anyMatch(row -> row.getDeveloperId() != developer)) {
            throw new IllegalArgumentException("A conversation history read requires one developer.");
        }
        owners.ofJob(developer);
        return queries.threadIds(
                workspaceId, ownFeedback.stream().map(Feedback::getId).toList());
    }

    /**
     * The pieces among these that pass the delivery policy now, in their order. It makes the check of the claim
     * ({@link FeedbackStoreService#check}) at the gate itself, because the policy service also records each answer: a
     * read is no egress, and its transaction is read-only.
     */
    @Transactional(readOnly = true)
    public List<Feedback> showable(long workspaceId, List<Feedback> ready) {
        var checks = gate.evaluateAll(workspaceId, ready, FeedbackCheckStage.EGRESS);
        return ready.stream()
                .filter(piece -> {
                    var check = checks.get(piece.getId());
                    return check != null && check.allowed();
                })
                .toList();
    }
}
