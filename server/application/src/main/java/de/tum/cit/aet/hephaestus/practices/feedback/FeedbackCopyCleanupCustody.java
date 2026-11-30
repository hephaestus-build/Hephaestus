package de.tum.cit.aet.hephaestus.practices.feedback;

import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import java.util.Collection;
import java.util.Comparator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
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
            if (feedback.lockByIdAndWorkspaceId(id, workspaceId).isEmpty()) continue;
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
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT, "An unresolved feedback copy still needs its cleanup receipt.");
            }
        }
    }
}
