package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.decision.FeedbackDecisionRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FeedbackVisibilityService {

    private final FeedbackDecisionRepository decisions;

    public boolean withdrawn(long workspaceId, UUID feedbackId) {
        return decisions.findCurrentVisibilityForFeedbackIds(workspaceId, List.of(feedbackId)).stream()
                .anyMatch(decision -> decision.getAction() == FeedbackDecisionAction.WITHDRAW);
    }
}
