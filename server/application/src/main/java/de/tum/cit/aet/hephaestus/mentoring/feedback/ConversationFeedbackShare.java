package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.spi.ConversationFeedback;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shares feedback rows while an earlier Slack reply is admitted. */
@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
class ConversationFeedbackShare implements ConversationFeedback {
    private final FeedbackRepository feedback;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void shareForReply(long workspaceId, Collection<UUID> feedbackIds) {
        if (!feedbackIds.isEmpty()) feedback.shareByIds(workspaceId, feedbackIds);
    }
}
