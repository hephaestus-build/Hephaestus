package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PostedCommentReferences implements PostedComments {
    private static final List<String> CONFIRMED_STATES =
            List.of(FeedbackCopyState.POSTED.name(), FeedbackCopyState.RETRACTED.name());
    private final FeedbackQueryRepository queries;

    @Override
    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    public List<DeliveredComment> issueSummaries(List<Long> itemIds) {
        if (itemIds.isEmpty()) return List.of();
        return queries
                .issueReceipts(itemIds.toArray(Long[]::new), FeedbackCopyKind.SUMMARY.name(), CONFIRMED_STATES)
                .stream()
                .map(PostedCommentReferences::comment)
                .toList();
    }

    @Override
    public List<DeliveredComment> onPullRequest(long workspaceId, long itemId) {
        return queries.pullRequestReceipts(workspaceId, itemId, CONFIRMED_STATES).stream()
                .map(PostedCommentReferences::comment)
                .toList();
    }

    private static DeliveredComment comment(FeedbackQueryRepository.Receipt row) {
        return new DeliveredComment(row.getExternalRef(), row.getUrl());
    }
}
