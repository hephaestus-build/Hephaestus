package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
    private static final List<String> CONFIRMED_STATES =
            List.of(FeedbackCopyState.POSTED.name(), FeedbackCopyState.RETRACTED.name());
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
    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    public List<DeliveredComment> issueSummaries(List<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        return queries
                .issueReceipts(itemIds.toArray(Long[]::new), FeedbackCopyKind.SUMMARY.name(), CONFIRMED_STATES)
                .stream()
                .map(PostedCommentsAdapter::comment)
                .toList();
    }

    @Override
    public List<DeliveredComment> onPullRequest(long workspaceId, long itemId) {
        return queries.pullRequestReceipts(workspaceId, itemId, CONFIRMED_STATES).stream()
                .map(PostedCommentsAdapter::comment)
                .toList();
    }

    @Override
    public Predicate<String> commandAnswers(long workspaceId, String tool, List<Long> commentIds) {
        return DeliveryKeys.commandAnswers(workspaceId, tool, commentIds);
    }

    private static DeliveredComment comment(FeedbackQueryRepository.Receipt row) {
        return new DeliveredComment(row.getExternalRef(), row.getUrl());
    }
}
