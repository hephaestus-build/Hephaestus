package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredMessage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

// Discussion edits change issue evidence; comments with recorded delivery provenance cannot review themselves.
@Component
public class IssueEvidenceVersion {

    private final StoredWorkReader stored;
    private final DeliveredIssueCommentLookup deliveredComments;

    public IssueEvidenceVersion(StoredWorkReader stored, DeliveredIssueCommentLookup deliveredComments) {
        this.stored = stored;
        this.deliveredComments = deliveredComments;
    }

    /**
     * The comments an issue review reads, as stored: non-empty, not Hephaestus's own, oldest first.
     */
    public List<StoredMessage> reviewedComments(long workspaceId, long issueId) {
        Set<Long> deliveredIds = deliveredComments.findForIssue(workspaceId, issueId);
        return stored.messages(issueId).reversed().stream()
                .filter(comment -> comment.body() != null && !comment.body().isBlank())
                .filter(comment -> !deliveredIds.contains(comment.nativeId()))
                .toList();
    }

    /** The version of the issue as stored now. */
    public ItemVersion of(long workspaceId, long issueId) {
        return of(workspaceId, stored.issue(issueId).orElseThrow(ScmItemAccess::gone));
    }

    public ItemVersion of(long workspaceId, StoredIssue issue) {
        var work = issue.work();
        List<@Nullable String> parts = new ArrayList<>();
        parts.add(work.title());
        parts.add(work.body());
        parts.add(work.state() == null ? null : work.state().name());
        parts.add(issue.stateReason());
        parts.add(issue.type());
        parts.add(work.milestone());
        parts.addAll(work.labels().stream().sorted().toList());
        parts.add(null);
        parts.addAll(work.assignees().stream()
                .map(ProviderUser::getLogin)
                .filter(Objects::nonNull)
                .sorted()
                .toList());
        parts.add(null);
        for (var comment : reviewedComments(workspaceId, work.id())) {
            var author = comment.author();
            parts.add(String.valueOf(comment.nativeId()));
            parts.add(author == null ? null : author.getLogin());
            parts.add(text(comment.createdAt()));
            parts.add(text(comment.updatedAt()));
            parts.add(comment.body());
        }
        var children = issue.children();
        if (children != null) {
            parts.add(null);
            parts.add("subIssues");
            parts.add(children.source());
            parts.add(String.valueOf(children.total()));
            parts.add(String.valueOf(children.completed()));
        }
        return ScmVersion.ofContentDigest(parts.toArray(String[]::new));
    }

    private static @Nullable String text(@Nullable Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
