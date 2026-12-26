package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
    public List<DeliveredComment> findForIssue(long issueId, ItemKind kind) {
        var ids = sources.issueItems(kind.value(), issueId);
        return ids.isEmpty() ? List.of() : posted.issueSummaries(ids);
    }

    @Override
    public CommentIds findForPullRequest(long workspaceId, long pullRequestId, ItemKind kind) {
        var item =
                items.pullRequestItem(workspaceId, kind.value(), pullRequestId).orElse(null);
        if (item == null) return new CommentIds(Set.of(), Set.of(), Set.of());
        var receipts = posted.onPullRequest(workspaceId, item.getId());
        if (receipts.isEmpty()) return new CommentIds(Set.of(), Set.of(), Set.of());
        var ids = tools.stream()
                .filter(tool -> tool.kind().name().equals(item.getTool()))
                .findFirst()
                .orElseThrow()
                .ids(receipts);
        var regular = new HashSet<Long>();
        var inline = new HashSet<Long>();
        var reviews = new HashSet<Long>();
        for (var receipt : items.recordedComments(
                workspaceId,
                item.getId(),
                item.getProviderId(),
                ids.general().toArray(Long[]::new),
                ids.inline().toArray(Long[]::new),
                ids.reviews().toArray(Long[]::new))) {
            switch (receipt.getKind()) {
                case "general" -> regular.add(receipt.getNativeId());
                case "inline" -> inline.add(receipt.getNativeId());
                case "review" -> reviews.add(receipt.getNativeId());
                default -> throw new IllegalStateException("Unknown delivered comment kind");
            }
        }
        return new CommentIds(Set.copyOf(regular), Set.copyOf(inline), Set.copyOf(reviews));
    }
}
