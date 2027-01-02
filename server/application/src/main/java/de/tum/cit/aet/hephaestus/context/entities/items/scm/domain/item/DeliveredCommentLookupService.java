package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CommentLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PostedComments;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DeliveredCommentLookupService
        implements DeliveredIssueCommentLookup, DeliveredPullRequestCommentLookup, CommentLinks {
    private final PostedComments posted;
    private final ScmItemQueryRepository items;
    private final StoredWorkReader stored;
    private final List<CommentReferences> tools;

    @Override
    public Set<Long> findForIssue(long workspaceId, long issueId) {
        for (var item : items.ofWork(workspaceId, new Long[] {issueId})) {
            String tool = item.getTool();
            if (new ItemKind(item.getKind()).isIssue() && tool != null)
                return references(tool).issueIds(posted.onWork(workspaceId, List.of(item.getId())));
        }
        return Set.of();
    }

    @Override
    public @Nullable String link(ProviderReference item, String receipt) {
        if (!(item instanceof ProviderReference.Visible visible) || visible.url() == null) return null;
        return link(visible.origin().provider(), visible.url(), receipt);
    }

    @Override
    public @Nullable String link(IntegrationKind tool, String page, String receipt) {
        return link(tool.name(), page, receipt);
    }

    private @Nullable String link(String provider, String page, String receipt) {
        return tools.stream()
                .filter(tool -> tool.kind().name().equals(provider))
                .findFirst()
                .flatMap(tool -> tool.fragment(receipt))
                .map(fragment -> page + "#" + fragment)
                .orElse(null);
    }

    private CommentReferences references(String kind) {
        return tools.stream()
                .filter(tool -> tool.kind().name().equals(kind))
                .findFirst()
                .orElseThrow();
    }

    @Override
    public CommentIds findForPullRequest(long workspaceId, long pullRequestId) {
        // A receipt belongs to the workspace that sent the comment.
        var regular = new HashSet<Long>();
        var inline = new HashSet<Long>();
        var inlineFeedback = new HashSet<Long>();
        var reviews = new HashSet<Long>();
        for (var item : items.ofWork(workspaceId, new Long[] {pullRequestId})) {
            String tool = item.getTool();
            if (!new ItemKind(item.getKind()).isChange() || tool == null) continue;
            var ids = references(tool).ids(posted.onWork(workspaceId, List.of(item.getId())));
            var general = stored.messages(pullRequestId);
            var onLines = stored.lineComments(pullRequestId, Integer.MAX_VALUE);
            for (var comment : general) {
                long id = comment.nativeId();
                if (ids.general().contains(id)) regular.add(id);
            }
            for (var comment : onLines) {
                long id = comment.nativeId();
                if (ids.inline().contains(id)) inlineFeedback.add(id);
                if (ids.inline().contains(id)) inline.add(id);
            }
            if (ids.reviews().isEmpty()) continue;
            stored.reviewsOf(pullRequestId).stream()
                    .map(StoredReview::nativeId)
                    .filter(ids.reviews()::contains)
                    .forEach(reviews::add);
        }
        return new CommentIds(Set.copyOf(regular), Set.copyOf(inline), Set.copyOf(reviews), Set.copyOf(inlineFeedback));
    }
}
