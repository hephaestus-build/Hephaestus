package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.LeftOutWords;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PullRequestContentSource {
    public static final SourceKind CORE = new SourceKind("scm.pull-request.core");
    public static final SourceKind CHECKS = PullRequestChecksRecord.KIND;
    public static final SourceKind DIFF = new SourceKind("scm.pull-request.diff");
    public static final SourceKind COMMENTS = new SourceKind("scm.pull-request.comments");
    public static final String RETAINED_BODY_UNKNOWN = "RETAINED_BODY_UNKNOWN";
    public static final String COMMITS_FILE = "context/commits.json";
    private final ObjectMapper objectMapper;
    private final StoredWorkReader stored;

    /** Observation time dates the stored work. The mirror sync time dates only the status fields. */
    public static ObjectNode occasionRecord(StoredChange change, ScmCapturedWork work, Instant observedAt) {
        var stored = change.work();
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        ObjectNode basis = result.putObject("basis");
        basis.put("other_fields", "OCCASION");
        putInstant(basis, "observed_at", observedAt);
        putInstant(basis, "mirror_synced_at", stored.syncedAt());
        result.put("pr_number", work.number());
        result.put("pr_url", work.url());
        result.put("repository_full_name", work.repositoryPath());
        // Preserve the pinned repository identity; the mirror supplies its provider only while it
        // still matches.
        result.put("repository_id", work.repositoryId());
        if (stored.repository().id() == work.repositoryId())
            result.put("server_id", stored.repository().serverId());
        result.put("source_branch", work.sourceBranch());
        result.put("target_branch", work.targetBranch());
        String reviewedHead = Objects.requireNonNull(work.head(), "Pinned pull request has no head");
        result.put("commit_sha", reviewedHead);
        result.put("subject_role", work.reviewSourceId() == null ? "AUTHOR" : "REVIEWER");

        result.put("title", work.title());
        result.put("body", work.body());
        if (stored.state() != null) result.put("state", stored.state().name());
        result.put("is_draft", change.draft());
        // Stated on its own because state alone does not carry it: a pull request the webhook
        // closed after the merge is stored CLOSED with merged_at set, and is merged.
        result.put("is_merged", change.merged());
        putInstant(result, "created_at", stored.createdAt());
        putInstant(result, "closed_at", stored.closedAt());
        putInstant(result, "merged_at", change.mergedAt());
        var counts = change.counts();
        if (counts != null) {
            result.put("additions", counts.additions());
            result.put("deletions", counts.deletions());
            result.put("changed_files", counts.changedFiles());
        }
        var author = stored.author();
        if (author != null) {
            result.put("author", author.getLogin());
            result.put("author_id", author.getNativeId());
            if (author.getType() == ProviderUser.Type.BOT) result.put("author_bot", true);
        }
        if (change.mergedBy() != null) result.put("merged_by", change.mergedBy().getLogin());
        ArrayNode labels = result.putArray("labels");
        stored.labels().stream().sorted().forEach(labels::add);
        ArrayNode assignees = result.putArray("assignees");
        stored.assignees().stream().map(ProviderUser::getLogin).sorted().forEach(assignees::add);
        if (stored.milestone() != null) result.put("milestone", stored.milestone());
        result.setAll(change.checksOf(reviewedHead));
        if (change.reviewDecision() != null) result.put("review_decision", change.reviewDecision());

        return result;
    }

    private static void putInstant(ObjectNode node, String field, @Nullable Instant instant) {
        if (instant != null) node.put(field, instant.toString());
    }

    public JsonNode commentsForRead(long changeId, Predicate<@Nullable ProviderUser> leftOut) {
        var comments = new ArrayList<>(stored.lineComments(changeId, 48));
        comments.removeIf(comment -> ReviewCommand.matches(comment.body()));
        comments.sort(
                Comparator.comparing(StoredLineComment::createdAt, Comparator.nullsLast(Comparator.naturalOrder())));
        var commentsArray = objectMapper.createArrayNode();
        for (var comment : comments) {
            var commentNode = objectMapper.createObjectNode();
            var author = comment.author();
            if (leftOut.test(author)) {
                // The marker keeps its place in the order, with nothing that leads to its author.
                commentsArray.add(commentNode.put("body", LeftOutWords.MARKER));
                continue;
            }
            commentNode.put("id", comment.id());
            if (comment.thread() != null)
                commentNode.put("thread", comment.thread().id());
            commentNode.put("path", comment.path());
            // A comment on the file has no line. An absent key says so, a line 0 would be an anchor.
            if (comment.line() != null) commentNode.put("line", comment.line());
            // LEFT is a line of the base, RIGHT a line of the head.
            if (comment.side() != null) commentNode.put("side", comment.side().name());
            if (Boolean.TRUE.equals(comment.outdated())) commentNode.put("outdated", true);
            if (comment.commit() != null) commentNode.put("commit_id", comment.commit());
            commentNode.put("body", comment.body());
            putInstant(commentNode, "created_at", comment.createdAt());
            if (author != null) {
                commentNode.put("author", author.getLogin());
                commentNode.put("author_id", author.getNativeId());
            }
            commentsArray.add(commentNode);
        }
        return commentsArray;
    }
}
