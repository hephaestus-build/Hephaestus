package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.platform.metrics.ReviewRefusalRecorder;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabEventAction;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabFieldUtils;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO.NoteAttributes;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processes GitLab diff note webhooks into {@link PullRequestReviewComment} + {@link PullRequestReviewThread}.
 * <p>
 * When a diff note webhook arrives, we:
 * <ol>
 *   <li>Check the native ID of the live merge request in the admitted project</li>
 *   <li>Create/find a thread using the discussion_id from the webhook payload</li>
 *   <li>Create the review comment within that thread</li>
 * </ol>
 * <p>
 * Note: GitLab webhook payloads include {@code discussion_id} in {@code object_attributes},
 * which uniquely identifies the discussion thread. Reply notes to the same discussion share
 * the same discussion_id, enabling correct thread grouping without waiting for GraphQL sync.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabDiffNoteWebhookProcessor extends BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabDiffNoteWebhookProcessor.class);

    private final PullRequestRepository pullRequestRepository;
    private final GitLabPullRequestReviewThreadProcessor threadProcessor;
    private final GitLabPullRequestReviewCommentProcessor reviewCommentProcessor;
    private final PullRequestReviewCommentRepository reviewCommentRepository;
    private final GitLabReviewReconciler reviewReconciler;
    private final MeterRegistry meters;

    public GitLabDiffNoteWebhookProcessor(
            GitLabUserService gitLabUserService,
            UserRepository userRepository,
            LabelRepository labelRepository,
            PullRequestRepository pullRequestRepository,
            GitLabPullRequestReviewThreadProcessor threadProcessor,
            GitLabPullRequestReviewCommentProcessor reviewCommentProcessor,
            PullRequestReviewCommentRepository reviewCommentRepository,
            GitLabReviewReconciler reviewReconciler,
            MeterRegistry meters) {
        super(gitLabUserService, userRepository, labelRepository);
        this.pullRequestRepository = pullRequestRepository;
        this.threadProcessor = threadProcessor;
        this.reviewCommentProcessor = reviewCommentProcessor;
        this.reviewCommentRepository = reviewCommentRepository;
        this.reviewReconciler = reviewReconciler;
        this.meters = meters;
    }

    /** A note on an issue or a missing parent cannot claim an existing merge request comment. */
    public boolean belongsToAnotherParent(long noteId, long providerId, @Nullable PullRequest parent) {
        return reviewCommentRepository
                .findByNativeIdAndProviderId(noteId, providerId)
                .filter(diff -> GitLabItemIdentity.refusesNote(noteId, parent, diff.getPullRequest()))
                .isPresent();
    }

    /**
     * Processes a diff note webhook event for a merge request.
     */
    @Transactional
    @Nullable
    public PullRequestReviewComment processDiffNote(GitLabNoteEventDTO event, ProcessingContext context) {
        NoteAttributes attrs = event.objectAttributes();
        GitLabNoteEventDTO.EmbeddedMergeRequest embeddedMr = event.mergeRequest();

        if (attrs == null || attrs.id() == null || embeddedMr == null || embeddedMr.iid() == null) {
            log.warn("Skipped diff note: reason=missingData");
            return null;
        }
        Long providerId = Objects.requireNonNull(context.providerId());
        PullRequest pr = pullRequestRepository
                .findForUpdateByRepositoryIdAndNumber(
                        Objects.requireNonNull(context.repository()).getId(), embeddedMr.iid())
                .orElse(null);
        if (pr == null
                || pr.getDeletedAt() != null
                || !pr.getNativeId().equals(embeddedMr.id())
                || !Objects.equals(context.providerId(), pr.getProviderId())) {
            log.warn("Skipped diff note: reason=unverifiedParent, noteId={}", attrs.id());
            return null;
        }

        if (skipsNoteOfErasedAuthor(attrs.authorId(), providerId)) {
            reviewCommentProcessor.withholdErasedNote(
                    attrs.id(), providerId, pr, Objects.requireNonNull(context.scopeId()));
            return null;
        }
        // The first read must hold the comment lock. The later write sees this same managed instance.
        if (reviewCommentRepository
                .findForUpdateByNativeIdAndProviderId(attrs.id(), Objects.requireNonNull(context.providerId()))
                .filter(stored -> GitLabItemIdentity.refusesNote(attrs.id(), pr, stored.getPullRequest()))
                .isPresent()) {
            return null;
        }

        // Extract position data from the webhook payload
        @SuppressWarnings("unchecked")
        Map<String, Object> position = attrs.position() instanceof Map ? (Map<String, Object>) attrs.position() : null;

        String filePath = null;
        Integer newLine = null;
        Integer oldLine = null;
        String newPath = null;
        String oldPath = null;
        String headSha = null;
        String baseSha = null;
        String startSha = null;

        if (position != null) {
            String np = GitLabFieldUtils.asString(position.get("new_path"));
            filePath = np != null ? np : GitLabFieldUtils.asString(position.get("old_path"));
            newLine = GitLabFieldUtils.toInteger(position.get("new_line"));
            oldLine = GitLabFieldUtils.toInteger(position.get("old_line"));
            newPath = GitLabFieldUtils.asString(position.get("new_path"));
            oldPath = GitLabFieldUtils.asString(position.get("old_path"));
            headSha = GitLabFieldUtils.asString(position.get("head_sha"));
            baseSha = GitLabFieldUtils.asString(position.get("base_sha"));
            startSha = GitLabFieldUtils.asString(position.get("start_sha"));
        }

        // Capture effectively final for lambda
        final String threadPath = filePath;
        final Integer threadLine = GitLabPullRequestReviewThreadProcessor.anchoredLine(newLine, oldLine);

        Instant createdAt = parseWebhookTimestamp(attrs.createdAt());
        Instant updatedAt = parseWebhookTimestamp(attrs.updatedAt());

        // Use the discussion_id from the webhook as the thread nativeId.
        // This correctly groups reply notes into the same thread and matches the
        // GraphQL sync's discussion-based threads. Falls back to note ID if absent.
        long threadNativeId;
        String discussionGid = null;
        if (attrs.discussionId() != null) {
            // Build the same GID format as the GraphQL sync uses, then hash with the same algorithm
            discussionGid = "gid://gitlab/Discussion/" + attrs.discussionId();
            threadNativeId = GitLabPullRequestReviewThreadProcessor.deterministicNativeId(discussionGid);
        } else {
            log.warn("Diff note webhook missing discussion_id, falling back to note ID: noteId={}", attrs.id());
            threadNativeId = attrs.id();
        }
        var webhookThreadData = new GitLabPullRequestReviewThreadProcessor.WebhookThreadData(
                threadNativeId, threadPath, threadLine, createdAt, updatedAt, discussionGid);
        PullRequestReviewThread thread = threadProcessor.findOrCreateWebhookThread(webhookThreadData, pr, providerId);
        if (thread == null) {
            return null;
        }

        User author = findAuthor(attrs.authorId(), event.user(), Objects.requireNonNull(context.providerId()));

        // Create the diff note data
        String noteGlobalId = "gid://gitlab/DiffNote/" + attrs.id();

        var noteData = new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                noteGlobalId,
                attrs.note(),
                attrs.url(),
                filePath,
                newLine,
                oldLine,
                newPath,
                oldPath,
                headSha,
                baseSha,
                startSha,
                createdAt,
                updatedAt);

        // Resolve parent: if the thread already has a starter comment, this note is a reply.
        // This mirrors GitLab's semantics where all notes in a discussion share the same
        // discussion_id; the earliest note is the thread starter and subsequent notes reply to it.
        PullRequestReviewComment inReplyTo = thread.getId() != null
                ? reviewCommentRepository
                        .findFirstByThreadIdOrderByCreatedAtAsc(thread.getId())
                        .filter(parent -> !Objects.equals(parent.getNativeId(), attrs.id()))
                        .orElse(null)
                : null;

        var review = inReplyTo == null && discussionGid != null && author != null
                ? reviewReconciler.findOrCreateCommentedReview(
                        pr,
                        author,
                        new GitLabReviewReconciler.Discussion(discussionGid, createdAt, reviewedCommit(event, pr)),
                        providerId,
                        context)
                : null;
        var commentContext = new GitLabPullRequestReviewCommentProcessor.CommentContext(
                thread,
                pr,
                author,
                providerId,
                inReplyTo,
                review,
                Objects.requireNonNull(context.scopeId()),
                false,
                attrs.authorId());
        PullRequestReviewComment comment =
                reviewCommentProcessor.findOrCreateComment(noteData, commentContext, CommentRead.UNCONFIRMED);

        if (comment != null) {
            log.debug("Processed diff note webhook: noteId={}, mrIid={}", attrs.id(), embeddedMr.iid());
        } else {
            // The writer stored nothing, as for a note it withheld for an erasure committed meanwhile.
            threadProcessor.deleteIfEmpty(thread, pr);
        }

        return comment;
    }

    /**
     * The commit that the note was written on, or {@code null} while the stored merge request is at another head than
     * the event states. The base is stored with the head: with the head of another moment it is no diff.
     */
    private @Nullable String reviewedCommit(GitLabNoteEventDTO event, PullRequest stored) {
        var note = event.objectAttributes();
        var mergeRequest = event.mergeRequest();
        if (note == null || mergeRequest == null || mergeRequest.lastCommit() == null) return null;
        if (!Objects.equals(mergeRequest.lastCommit().id(), stored.getHeadRefOid())) {
            // An edit reports the same review again.
            if (event.actionType() == GitLabEventAction.CREATE)
                ReviewRefusalRecorder.record(meters, "submission", "EVENT_HEAD_NOT_STORED");
            return null;
        }
        return note.originalPosition() instanceof Map<?, ?> position
                        && position.get("head_sha") instanceof String commit
                        && commit.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                ? commit
                : null;
    }

    @Nullable
    private static Instant parseWebhookTimestamp(@Nullable String value) {
        // Delegates to BaseGitLabProcessor which handles both webhook format
        // ("2026-01-31 19:03:35 +0100") and ISO-8601 ("2026-01-31T19:03:35Z")
        return parseGitLabTimestamp(value);
    }
}
