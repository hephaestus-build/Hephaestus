package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.spi.SyncedReviewCommand;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitLab merge request diff notes mapped to {@link PullRequestReviewComment}.
 * <p>
 * GitLab diff notes (notes with a {@code position}) are the equivalent of GitHub's
 * pull request review comments. Each diff note belongs to a discussion (thread).
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabPullRequestReviewCommentProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabPullRequestReviewCommentProcessor.class);

    private final PullRequestReviewCommentRepository commentRepository;
    private final PullRequestRepository pullRequestRepository;
    private final PullRequestReviewRepository reviewRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final GitLabUserService gitLabUserService;
    private final EntityManager entityManager;

    private final Clock clock;

    public GitLabPullRequestReviewCommentProcessor(
            PullRequestReviewCommentRepository commentRepository,
            PullRequestRepository pullRequestRepository,
            PullRequestReviewRepository reviewRepository,
            ApplicationEventPublisher eventPublisher,
            GitLabUserService gitLabUserService,
            EntityManager entityManager,
            Clock clock) {
        this.clock = clock;
        this.entityManager = entityManager;
        this.commentRepository = commentRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.reviewRepository = reviewRepository;
        this.eventPublisher = eventPublisher;
        this.gitLabUserService = gitLabUserService;
    }

    /**
     * Data record for a GitLab diff note extracted from GraphQL or webhook data.
     * <p>
     * Position fields map to GitLab's {@code DiffPosition}: {@code new_path}/{@code old_path}
     * for file path (deletion falls back to {@code old_path}), {@code new_line}/{@code old_line}
     * for diff lines, and {@code head_sha}/{@code base_sha}/{@code start_sha} for diff refs.
     */
    public record DiffNoteData(
            String noteGlobalId,
            @Nullable String body,
            @Nullable String url,
            @Nullable String filePath,
            @Nullable Integer newLine,
            @Nullable Integer oldLine,
            @Nullable String newPath,
            @Nullable String oldPath,
            @Nullable String headSha,
            @Nullable String baseSha,
            @Nullable String startSha,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt) {}

    /**
     * Groups the contextual parameters needed to find or create a review comment. {@code authorId} is GitLab's user ID of
     * the note's author, which decides the erased check also when {@code author} resolves to nobody.
     */
    public record CommentContext(
            PullRequestReviewThread thread,
            PullRequest pr,
            @Nullable User author,
            Long providerId,
            @Nullable PullRequestReviewComment inReplyTo,
            @Nullable PullRequestReview review,
            Long scopeId,
            boolean authoritative,
            @Nullable Long authorId) {}

    /**
     * Finds or creates a review comment from a GitLab diff note.
     *
     * @param data the diff note data
     * @param context the contextual parameters (thread, PR, author, providerId, inReplyTo, scopeId)
     * @return the persisted comment entity, or null if noteGlobalId is invalid
     */
    @Transactional
    @Nullable
    public PullRequestReviewComment findOrCreateComment(DiffNoteData data, CommentContext context) {
        return findOrCreateComment(data, context, new CommentRead(null, false));
    }

    @Transactional
    public @Nullable PullRequestReviewComment findOrCreateComment(
            DiffNoteData data, CommentContext context, CommentRead read) {
        long nativeId;
        try {
            nativeId = GitLabSyncConstants.extractNumericId(data.noteGlobalId());
        } catch (IllegalArgumentException e) {
            log.warn("Skipped diff note: reason=invalidGlobalId, gid={}", data.noteGlobalId());
            return null;
        }

        Long providerId = context.providerId();

        // The row lock comes first, so the check below sees an erasure that blanked the row before this write. A later
        // erasure waits for this write and blanks the row if it still names the person. A new note, or one stored under
        // another author, is covered by the item text trigger and the restricted-identity sweep (#6208).
        Optional<PullRequestReviewComment> existing =
                commentRepository.findForUpdateByNativeIdAndProviderId(nativeId, providerId);
        // Instance-wide note ids cannot move a diff note to another merge request. A note with no merge request is
        // another merge request's note too.
        if (existing.filter(comment -> !ofMergeRequest(comment, context.pr())).isPresent()) {
            log.warn("Skipped diff note: reason=belongsToAnotherMergeRequest, nativeId={}", nativeId);
            return null;
        }
        // Checked again under the lock, as an erasure can commit after the caller's check. GitLab's author ID decides,
        // also when the author resolves to nobody.
        if (BaseGitLabProcessor.skipped(gitLabUserService.erased(providerId, context.authorId()))) {
            PullRequestReviewComment withheld = existing.map(
                            comment -> withhold(comment, context.pr(), context.scopeId()))
                    .orElse(null);
            // The caller may have created the note's COMMENTED review for this write.
            PullRequestReview created = context.review();
            if (created != null && created.getId() != null)
                deleteIfEmpty(created.getId(), context.pr(), createSyncContext(context.pr(), context.scopeId()));
            return withheld;
        }
        CommentContext managed = managedContext(context);
        return existing.map(comment -> updateComment(comment, data, managed))
                .orElseGet(() -> createComment(nativeId, data, managed, read));
    }

    /**
     * Withholds a diff note that GitLab names an erased person as the author of. A new one is stored nowhere. A stored
     * one keeps no author, no words and no review, as their erasure leaves a note: an earlier release stored some notes
     * under the person who edited them, where the erasure, which finds a person's notes by author, does not see them
     * (#6206). The stored row keeps its place in its thread, so a reply to it stays a reply on every path. Note ids are
     * instance-wide, so only a note of the webhook's merge request is withheld: a webhook cannot reach another repository's.
     *
     * @return the stored row, or null when the merge request stores none
     */
    @Transactional
    public @Nullable PullRequestReviewComment withholdErasedNote(
            long nativeId, Long providerId, PullRequest pr, Long scopeId) {
        return commentRepository
                .findForUpdateByNativeIdAndProviderId(nativeId, providerId)
                .filter(comment -> ofMergeRequest(comment, pr))
                .map(comment -> withhold(comment, pr, scopeId))
                .orElse(null);
    }

    /**
     * Withholds the locked note of the merge request, then reloads it, so the session holds no words that a later flush
     * could write.
     */
    private PullRequestReviewComment withhold(PullRequestReviewComment comment, PullRequest pr, Long scopeId) {
        PullRequestReview review = comment.getReview();
        if (commentRepository.withhold(Objects.requireNonNull(comment.getId())) == 0) return comment;
        entityManager.refresh(comment);
        EventContext eventContext = createSyncContext(pr, scopeId);
        if (review != null) deleteIfEmpty(Objects.requireNonNull(review.getId()), pr, eventContext);
        eventPublisher.publishEvent(
                new ScmDomainEvent.ReviewCommentAuthorCorrected(comment.getId(), null, eventContext));
        log.debug("Withheld diff note of an erased author: commentId={}", comment.getId());
        return comment;
    }

    /** Whether a diff note has a stored row, which keeps its place in its thread also when its author was erased. */
    public boolean isStored(String noteGlobalId, Long providerId) {
        try {
            return commentRepository.existsByNativeIdAndProviderId(
                    GitLabSyncConstants.extractNumericId(noteGlobalId), providerId);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Sync hands over detached parents and reviews; collections and event references belong to this write. */
    private CommentContext managedContext(CommentContext context) {
        PullRequest parent = pullRequestRepository
                .findById(Objects.requireNonNull(context.pr().getId()))
                .orElseThrow(() -> new IllegalStateException("The reviewed merge request no longer exists"));
        PullRequestReview review = context.review();
        if (review != null) {
            review = reviewRepository
                    .findById(Objects.requireNonNull(review.getId()))
                    .orElseThrow(() -> new IllegalStateException("The comment's review no longer exists"));
        }
        return new CommentContext(
                context.thread(),
                parent,
                context.author(),
                context.providerId(),
                context.inReplyTo(),
                review,
                context.scopeId(),
                context.authoritative(),
                context.authorId());
    }

    private PullRequestReviewComment updateComment(
            PullRequestReviewComment existing, DiffNoteData data, CommentContext context) {
        // An older webhook would restore older words (sync-lifecycle.mdx).
        if (existing.getUpdatedAt() != null
                && data.updatedAt() != null
                && data.updatedAt().isBefore(existing.getUpdatedAt())) {
            log.debug("Skipped stale diff note: commentId={}", existing.getId());
            return existing;
        }
        PullRequestReviewThread thread = context.thread();
        PullRequest pr = context.pr();
        Long scopeId = Objects.requireNonNull(context.scopeId());
        Set<String> changedFields = new HashSet<>();
        String sanitizedBody = PostgresStringUtils.sanitize(data.body());
        if (sanitizedBody != null && !sanitizedBody.equals(existing.getBody())) {
            existing.setBody(sanitizedBody);
            changedFields.add("body");
        }
        User author = context.author();
        PullRequestReview previousReview = null;
        if (author != null && BaseGitLabProcessor.replacesAuthor(author, existing.getAuthor())) {
            existing.setAuthor(author);
            changedFields.add("author");
            // A review by someone who did not write the note would misattribute it: the note moves to its author's
            // review, or to none for a reply. Only the comment's side is set, as the review's comments remove orphans.
            PullRequestReview review = context.review();
            previousReview = existing.getReview();
            if (!sameReview(previousReview, review)) {
                if (review != null) review.addComment(existing);
                else existing.setReview(null);
                changedFields.add("review");
            } else {
                previousReview = null;
            }
        }
        // Reconcile thread: move comment to the authoritative sync-created thread
        // if it was originally created by a webhook with a different thread
        if (existing.getThread() == null || !existing.getThread().getId().equals(thread.getId())) {
            existing.setThread(thread);
            changedFields.add("thread");
        }
        if (context.authoritative() && !Objects.equals(existing.getInReplyTo(), context.inReplyTo())) {
            existing.setInReplyTo(context.inReplyTo());
            changedFields.add("inReplyTo");
        }
        // Backfill the review link when a synthetic COMMENTED review is now available
        if (existing.getReview() == null && context.review() != null) {
            context.review().addComment(existing);
            changedFields.add("review");
        }
        if (data.updatedAt() != null) {
            existing.setUpdatedAt(data.updatedAt());
        }
        if (changedFields.isEmpty()) {
            return existing;
        }
        PullRequestReviewComment saved = commentRepository.save(existing);
        log.debug("Updated diff note: nativeId={}", saved.getNativeId());
        if (changedFields.contains("author")) {
            EventContext eventContext = createSyncContext(pr, scopeId);
            // An earlier release could store an editor's synthetic COMMENTED review for this note; with no note left,
            // it names a review that the editor never wrote.
            if (previousReview != null) deleteIfEmpty(Objects.requireNonNull(previousReview.getId()), pr, eventContext);
            eventPublisher.publishEvent(new ScmDomainEvent.ReviewCommentAuthorCorrected(
                    saved.getId(), Objects.requireNonNull(author).getId(), eventContext));
        }

        eventPublisher.publishEvent(new ScmDomainEvent.ReviewCommentEdited(
                ScmEventPayload.ReviewCommentData.from(saved),
                pr.getId(),
                changedFields,
                createSyncContext(pr, scopeId)));
        return saved;
    }

    private PullRequestReviewComment createComment(
            long nativeId, DiffNoteData data, CommentContext context, CommentRead read) {
        PullRequestReviewComment comment = new PullRequestReviewComment();
        comment.setNativeId(nativeId);
        comment.setProviderId(Objects.requireNonNull(context.providerId()));
        comment.setPullRequest(context.pr());
        comment.setThread(context.thread());

        String sanitizedBody = PostgresStringUtils.sanitize(data.body());
        comment.setBody(sanitizedBody != null ? sanitizedBody : "");

        // GitLab uses old_path for deleted files.
        String path = resolvePath(data);
        comment.setPath(path);

        // Line numbers — preserve nullability semantics on the int/int columns (0 == "not
        // present").
        // A note on a removed line has only old_line; that is its line, on the LEFT side below.
        Integer line = GitLabPullRequestReviewThreadProcessor.anchoredLine(data.newLine(), data.oldLine());
        comment.setLine(line != null ? line : 0);
        comment.setOriginalLine(data.oldLine() != null ? data.oldLine() : 0);

        // Side: RIGHT if comment anchored on new side (new_line set), LEFT if only old_line
        // present.
        comment.setSide(deriveSide(data.newLine(), data.oldLine()));
        // GraphQL DiffPosition doesn't expose a per-note multi-line range; start_side mirrors side.
        comment.setStartSide(comment.getSide());

        // Commit SHAs: head_sha / base_sha come from diffRefs. Fall back to start_sha
        // when base_sha is absent (GitLab may omit base_sha on rebased MRs but always
        // emits start_sha for the compared branch).
        comment.setCommitId(data.headSha() != null ? data.headSha() : "");
        String originalSha = data.baseSha() != null ? data.baseSha() : data.startSha();
        comment.setOriginalCommitId(originalSha != null ? originalSha : "");

        // GitLab doesn't expose an author association.
        comment.setAuthorAssociation(null);

        // Reconstruct a minimal unified-diff header stub from position data so downstream
        // consumers that expect a diff_hunk have a parseable `@@ -a,b +c,d @@` anchor.
        // GitLab's GraphQL DiffPosition does NOT expose line_range, so we can only emit a
        // 1-line range at the commented position.
        comment.setDiffHunk(buildDiffHunkStub(data.oldLine(), data.newLine()));

        // HTML URL
        comment.setHtmlUrl(data.url() != null ? data.url() : "");

        // Timestamps
        comment.setCreatedAt(data.createdAt());
        comment.setUpdatedAt(data.updatedAt());

        // Relationships
        if (context.author() != null) {
            comment.setAuthor(context.author());
        }
        if (context.inReplyTo() != null) {
            comment.setInReplyTo(context.inReplyTo());
        }
        if (context.review() != null) {
            context.review().addComment(comment);
        }

        PullRequestReviewComment saved = commentRepository.save(comment);
        log.debug("Created diff note: nativeId={}, path={}, line={}", nativeId, path, data.newLine());

        eventPublisher.publishEvent(new ScmDomainEvent.ReviewCommentCreated(
                ScmEventPayload.ReviewCommentData.from(saved),
                context.pr().getId(),
                createSyncContext(context.pr(), Objects.requireNonNull(context.scopeId()))));

        var author = context.author();
        Long authorId = author == null ? null : author.getNativeId();
        if (context.authoritative()
                && authorId != null
                && read.canRecover(
                        nativeId,
                        data.body(),
                        data.createdAt(),
                        data.updatedAt(),
                        context.pr().getHeadRefOid())) {
            var repository = context.pr().requireRepository();
            eventPublisher.publishEvent(new SyncedReviewCommand(
                    IntegrationKind.GITLAB,
                    context.scopeId(),
                    context.pr().getId(),
                    context.providerId(),
                    authorId,
                    nativeId,
                    repository.getNativeId(),
                    repository.getNameWithOwner(),
                    context.pr().getNumber(),
                    context.pr().getNativeId(),
                    context.thread().getNodeId(),
                    data.createdAt()));
        }
        return saved;
    }

    /** Deletes a COMMENTED review that no note names any more, and its facts with it. */
    private void deleteIfEmpty(long reviewId, PullRequest pr, EventContext eventContext) {
        if (reviewRepository.deleteEmptyCommented(reviewId) > 0) {
            log.debug("Deleted empty COMMENTED review: reviewId={}", reviewId);
            eventPublisher.publishEvent(new ScmDomainEvent.ReviewDeleted(reviewId, pr.getId(), eventContext));
        }
    }

    private static boolean ofMergeRequest(PullRequestReviewComment comment, PullRequest pr) {
        return comment.getPullRequest() != null
                && Objects.equals(comment.getPullRequest().getId(), pr.getId());
    }

    private static boolean sameReview(@Nullable PullRequestReview stored, @Nullable PullRequestReview review) {
        return stored == null ? review == null : review != null && Objects.equals(stored.getId(), review.getId());
    }

    private EventContext createSyncContext(PullRequest pr, Long scopeId) {
        RepositoryRef repoRef =
                pr.getRepository() != null ? Objects.requireNonNull(RepositoryRef.from(pr.getRepository())) : null;
        return EventContext.forSync(
                scopeId, Objects.requireNonNull(repoRef), IdentityProviderType.GITLAB, clock.instant());
    }

    /**
     * Resolves the file path a diff note anchors to. Precedence: {@code new_path}
     * (the file's current-side path, populated for additions/modifications), then
     * {@code old_path} (populated for deletions), then GitLab's pre-resolved
     * {@code filePath}, then empty string.
     */
    static String resolvePath(DiffNoteData data) {
        if (data.newPath() != null && !data.newPath().isBlank()) {
            return data.newPath();
        }
        if (data.oldPath() != null && !data.oldPath().isBlank()) {
            return data.oldPath();
        }
        if (data.filePath() != null && !data.filePath().isBlank()) {
            return data.filePath();
        }
        return "";
    }

    /**
     * Derives the diff side a note anchors on:
     * <ul>
     *   <li>{@code RIGHT} when {@code new_line} is set (note on the current/head side)</li>
     *   <li>{@code LEFT} when only {@code old_line} is set (note on the base side — typically a deletion)</li>
     *   <li>{@code RIGHT} as a safe default when neither line is provided (matches GitHub mapper fallback)</li>
     * </ul>
     */
    static PullRequestReviewComment.@Nullable Side deriveSide(@Nullable Integer newLine, @Nullable Integer oldLine) {
        if (newLine != null) {
            return PullRequestReviewComment.Side.RIGHT;
        }
        if (oldLine != null) {
            return PullRequestReviewComment.Side.LEFT;
        }
        return PullRequestReviewComment.Side.RIGHT;
    }

    /**
     * Builds a minimal unified-diff header stub (single-line range) so consumers that
     * parse {@code diff_hunk} don't choke on a null value. GitLab's GraphQL
     * {@code DiffPosition} does not expose a multi-line range, so this stub intentionally
     * covers only the anchored line. Returns {@code null} when neither line is provided.
     */
    @Nullable
    static String buildDiffHunkStub(@Nullable Integer oldLine, @Nullable Integer newLine) {
        int o = oldLine != null && oldLine > 0 ? oldLine : 0;
        int n = newLine != null && newLine > 0 ? newLine : 0;
        if (o == 0 && n == 0) {
            return null;
        }
        return String.format("@@ -%d,1 +%d,1 @@", o, n);
    }
}
