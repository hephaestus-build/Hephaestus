package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PostedComments;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DeliveredCommentLookupService implements DeliveredIssueCommentLookup, DeliveredPullRequestCommentLookup {
    private final PostedComments posted;
    private final ScmItemQueryRepository items;
    private final StoredWorkReader stored;
    private final List<CommentReferences> tools;

    @Override
    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    public Set<Long> findForIssue(long issueId, ItemKind kind) {
        record Source(long workspace, String tool) {}
        var tools = new HashMap<Source, List<Long>>();
        for (var item : items.inEachWorkspace(issueId)) {
            String tool = item.getTool();
            if (item.getKind().equals(kind.value()) && tool != null)
                tools.computeIfAbsent(new Source(item.getWorkspaceId(), tool), ignored -> new ArrayList<>())
                        .add(item.getId());
        }
        var comments = new HashSet<Long>();
        tools.forEach((source, ids) -> comments.addAll(
                references(source.tool()).issueIds(posted.onWork(source.workspace(), ids))));
        return Set.copyOf(comments);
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
        for (var item : items.inEachWorkspace(pullRequestId)) {
            String tool = item.getTool();
            if (item.getWorkspaceId() != workspaceId || !item.getKind().equals(kind.value()) || tool == null) continue;
            var ids = references(tool).ids(posted.onWork(workspaceId, List.of(item.getId())));
            var general = stored.messages(pullRequestId);
            var onLines = stored.lineComments(pullRequestId, Integer.MAX_VALUE);
            var answer = posted.commandAnswers(
                    workspaceId,
                    tool,
                    Stream.concat(
                                    general.stream().map(StoredMessage::nativeId),
                                    onLines.stream().map(StoredLineComment::nativeId))
                            .toList());
            for (var comment : general) {
                long id = comment.nativeId();
                if (ids.general().contains(id) || isAnswer(answer, comment.body())) regular.add(id);
            }
            for (var comment : onLines) {
                long id = comment.nativeId();
                if (ids.inline().contains(id)) inlineFeedback.add(id);
                if (ids.inline().contains(id) || isAnswer(answer, comment.body())) inline.add(id);
            }
            if (ids.reviews().isEmpty()) continue;
            stored.reviewsOf(pullRequestId).stream()
                    .map(StoredReview::nativeId)
                    .filter(ids.reviews()::contains)
                    .forEach(reviews::add);
        }
        return new CommentIds(Set.copyOf(regular), Set.copyOf(inline), Set.copyOf(reviews), Set.copyOf(inlineFeedback));
    }

    private static boolean isAnswer(Predicate<String> answer, @Nullable String body) {
        return body != null && body.contains(WorkspaceScmProjection.HEPHAESTUS_MARKER) && answer.test(body);
    }
}
