package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class PostedCommentsAdapter implements PostedComments {
    private final IntegrationActions actions;
    private final FeedbackQueryRepository queries;
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void removed(long workspaceId, long itemId, List<String> references) {
        var owners = queries.commentsOn(workspaceId, itemId, references);
        if (owners.isEmpty()) return;
        var held = feedback.lockIds(workspaceId, owners.toArray(UUID[]::new));
        copies.removed(workspaceId, held, references);
    }

    @Override
    public List<DeliveredComment> onWork(long workspaceId, List<Long> itemIds) {
        return actions.comments(workspaceId, itemIds).stream().map(DeliveredComment::new).toList();
    }

    @Override
    public Predicate<String> commandAnswers(long workspaceId, String tool, List<Long> commentIds) {
        return DeliveryKeys.commandAnswers(workspaceId, tool, commentIds);
    }
}
