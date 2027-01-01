package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import jakarta.persistence.EntityManager;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class PostedCommentsAdapter implements PostedComments {
    // Building the dispatcher also builds the providers that report deleted comments here.
    private final ObjectProvider<IntegrationActions> actions;
    private final ObjectProvider<ItemPlans> plans;
    private final OwnerScope owners;
    private final EntityManager entities;

    @Override
    public List<String> present(long workspaceId, long itemId) {
        return plans.getObject().present(workspaceId, itemId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void removed(long workspaceId, long itemId, List<String> references) {
        // One provider transaction can report the same deletion in several workspaces.
        entities.flush();
        owners.inWorkspaceJob(workspaceId, () -> {
            plans.getObject().removed(workspaceId, itemId, references);
            entities.flush();
        });
    }

    @Override
    public List<DeliveredComment> onWork(long workspaceId, List<Long> itemIds) {
        return actions.getObject().comments(workspaceId, itemIds).stream()
                .map(DeliveredComment::new)
                .toList();
    }

    @Override
    public Predicate<String> commandAnswers(long workspaceId, String tool, List<Long> commentIds) {
        return DeliveryKeys.commandAnswers(workspaceId, tool, commentIds);
    }
}
