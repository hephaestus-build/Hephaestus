package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FeedbackCopyCleanupCustody {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final AgentActions actions;

    /**
     * Refuses while a copy of one of these feedback may still be written: its write started, it never posted, and no
     * readback proved it absent. A conversation copy whose receipt settled it passes, also unconfirmed, as a posted one
     * does: its turn ended, so nothing writes it any more. Each caller then treats it as a posted conversation copy. The
     * person erasure redacts the answers of its turn and its admission decides whether a Slack reply needs an
     * administrator's removal first (#5440). A claim that no receipt settled yet still refuses (#5449). An edit of a
     * comment that Hephaestus posted passes too, also when no read can prove the edit: the copy names that comment,
     * which holds the old or the new words, so the caller treats it as a posted copy.
     * {@link FeedbackCopyRepository#UNRESOLVED} is the same rule in SQL.
     */
    @Transactional
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        refuseUnacknowledged(workspaceId, feedbackIds);
    }

    private void refuseUnacknowledged(long workspaceId, Collection<UUID> feedbackIds) {
        for (UUID id : feedbackIds.stream()
                .sorted(Comparator.comparing(UUID::toString))
                .toList()) {
            var row = feedback.lockByIdAndWorkspaceId(id, workspaceId);
            if (row.isEmpty()) continue;
            for (var copy : copies.lockByFeedbackId(workspaceId, id)) {
                // A copy that readback proved absent needs no cleanup, whether it failed or was then withheld.
                boolean absent =
                        (copy.getState() == FeedbackCopyState.FAILED || copy.getState() == FeedbackCopyState.WITHHELD)
                                && copy.getReadback() == FeedbackCopyReadback.ABSENT;
                // A receipt that did not post the copy always records why; a claim leaves last_error empty.
                boolean settledConversationCopy =
                        copy.getKind() == FeedbackCopyKind.CHAT_TURN && copy.getLastError() != null;
                if (!absent
                        && !settledConversationCopy
                        && copy.getPostedAt() == null
                        && copy.getEditedRef() == null
                        && (copy.getWriteStartedAt() != null || copy.getState() == FeedbackCopyState.WRITE_STARTED))
                    throw unresolvedCopy(
                            workspaceId,
                            String.valueOf(row.get().getReviewId()),
                            id.toString(),
                            String.valueOf(copy.getId()),
                            copy.getKind());
            }
        }
    }

    /**
     * {@link #requireAcknowledged} for a caller that deletes these feedback in the same transaction: it also ends the
     * hold that their uncertain writes have on later sends to the same work.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(long workspaceId, Collection<UUID> feedbackIds) {
        refuseUnacknowledged(workspaceId, feedbackIds);
        ErasedFeedbackWrites.release(actions, workspaceId, feedbackIds);
    }

    /**
     * The refusal for a copy whose provider write started and that no receipt settled. Every caller that waits for such
     * a copy gives this text: it names the copy and what settles it, the delivery check for a copy on the work and the
     * turn's receipt for an answer. A person erasure lists the copy by {@link #unresolvedLocator}.
     */
    public static PersonDataCopyUnresolved unresolvedCopy(
            long workspaceId,
            @Nullable String reviewId,
            String feedbackId,
            String copyId,
            @Nullable FeedbackCopyKind kind) {
        String copy = "Feedback copy " + copyId + " of feedback " + feedbackId
                + (reviewId == null ? "" : " in review " + reviewId) + " (workspace " + workspaceId + ")";
        return new PersonDataCopyUnresolved(
                kind == FeedbackCopyKind.CHAT_TURN
                        ? copy + " is in an answer of Hephaestus that has no receipt yet."
                                + " Try again when the answer's turn has ended and its receipt settled the copy."
                        : copy + " has an unresolved provider write."
                                + " Open that feedback and select Check delivery."
                                + " Try again when the check has confirmed the copy or proved it absent.",
                List.of(new ExternalDelivery(workspaceId, unresolvedLocator(feedbackId, copyId, kind))));
    }

    /** How the person data request page lists a copy whose provider write is unresolved. */
    public static String unresolvedLocator(String feedbackId, String copyId, @Nullable FeedbackCopyKind kind) {
        return "Feedback copy " + copyId + " of feedback " + feedbackId
                + (kind == FeedbackCopyKind.CHAT_TURN
                        ? ": an answer without a receipt. Wait until its turn has ended."
                        : ": unresolved provider write. Open that feedback and select Check delivery.");
    }
}
