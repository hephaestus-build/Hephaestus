package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DeliveredCommentLookupService implements DeliveredIssueCommentLookup, DeliveredPullRequestCommentLookup {
    private final PostedComments posted;
    private final ScmItemSourceQuery sources;
    private final ScmItemQueryRepository items;
    private final List<CommentReferences> tools;

    @Override
    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    public Set<Long> findForIssue(long issueId, ItemKind kind) {
        var matches = sources.issueItems(kind.value(), issueId);
        if (matches.isEmpty()) return Set.of();
        var ids = matches.stream().map(ScmItemSourceQuery.IssueItem::id).toList();
        return references(matches.getFirst().tool()).issueIds(posted.issueSummaries(ids));
    }

    private CommentReferences references(String kind) {
        return tools.stream()
                .filter(tool -> tool.kind().name().equals(kind))
                .findFirst()
                .orElseThrow();
    }

    @Override
    public CommentIds findForPullRequest(long workspaceId, long pullRequestId, ItemKind kind) {
        // The mirrored discussion contains comments posted through any import of this pull request.
        var regular = new HashSet<Long>();
        var inline = new HashSet<Long>();
        var inlineFeedback = new HashSet<Long>();
        var reviews = new HashSet<Long>();
        for (var item : items.pullRequestItems(workspaceId, kind.value(), pullRequestId)) {
            var receipts = posted.onPullRequest(workspaceId, item.getId());
            var ids = references(item.getTool()).ids(receipts);
            var comments = items.pullRequestComments(
                    workspaceId,
                    item.getId(),
                    item.getProviderId(),
                    WorkspaceScmProjection.HEPHAESTUS_MARKER,
                    ids.reviews().toArray(Long[]::new));
            var answer = posted.commandAnswers(
                    workspaceId,
                    item.getTool(),
                    comments.stream()
                            .filter(comment -> !comment.getKind().equals("review"))
                            .map(ScmItemQueryRepository.PullRequestComment::getNativeId)
                            .toList());
            for (var comment : comments) {
                long id = comment.getNativeId();
                String body = comment.getBody();
                boolean reply = body != null && answer.test(body);
                switch (comment.getKind()) {
                    case "general" -> {
                        if (ids.general().contains(id) || reply) regular.add(id);
                    }
                    case "inline" -> {
                        if (ids.inline().contains(id)) inlineFeedback.add(id);
                        if (ids.inline().contains(id) || reply) inline.add(id);
                    }
                    case "review" -> reviews.add(id);
                    default -> throw new IllegalStateException("Unknown delivered comment kind");
                }
            }
        }
        return new CommentIds(Set.copyOf(regular), Set.copyOf(inline), Set.copyOf(reviews), Set.copyOf(inlineFeedback));
    }
}
