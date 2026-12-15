package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import java.util.Collection;
import java.util.Comparator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class FeedbackCopyCleanupCustody {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;

    /**
     * Refuses while a copy of one of these feedback may still be written: its write started, it never posted, and no
     * readback proved it absent. A conversation copy whose receipt settled it passes, also unconfirmed, as a posted one
     * does: its turn ended, so nothing writes it any more. Each caller then treats it as a posted conversation copy. The
     * person erasure redacts the answers of its turn and its admission decides whether a Slack reply needs an
     * administrator's removal first (#5440). A claim that no receipt settled yet still refuses (#5449).
     * {@link FeedbackCopyRepository#UNRESOLVED} is the same rule in SQL.
     */
    @Transactional
    public void requireAcknowledged(long workspaceId, Collection<UUID> feedbackIds) {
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
                        && (copy.getWriteStartedAt() != null || copy.getState() == FeedbackCopyState.WRITE_STARTED))
                    throw unresolvedCopy(
                            workspaceId,
                            String.valueOf(row.get().getReviewId()),
                            id.toString(),
                            String.valueOf(copy.getId()));
            }
        }
    }

    /**
     * The refusal for a copy whose provider write started and that no receipt settled. Every caller that waits for such
     * a copy gives this text: it names the copy and the delivery check that settles it.
     */
    public static ResponseStatusException unresolvedCopy(
            long workspaceId, @Nullable String reviewId, String feedbackId, String copyId) {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Feedback copy " + copyId + " of feedback " + feedbackId
                        + (reviewId == null ? "" : " in review " + reviewId)
                        + " (workspace " + workspaceId + ") has an unresolved provider write."
                        + " Open that feedback and select Check delivery, or send POST"
                        + " /api/workspaces/{workspaceSlug}/practices/reviews/feedback/" + feedbackId + "/recheck."
                        + " Try again when the check has confirmed the copy or proved it absent.");
    }
}
