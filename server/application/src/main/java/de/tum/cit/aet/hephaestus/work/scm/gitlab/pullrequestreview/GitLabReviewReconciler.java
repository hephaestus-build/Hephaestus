package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreview;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ReviewAttribution;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reconciles GitLab MR discussion starters into {@link PullRequestReview} rows
 * with state {@link PullRequestReview.State#COMMENTED}.
 * <p>
 * Unlike GitHub, GitLab has no first-class "review" entity. We derive one COMMENTED
 * review for the starter of a discussion so that inline feedback is attributed
 * to a review, as on GitHub. Approvals are handled separately (see
 * {@code GitLabMergeRequestReadiness}).
 * <p>
 * Idempotency: a deterministic {@code nativeId} is derived by hashing
 * {@code (discussionGlobalId, authorNativeId)}; re-running the sync reuses the same
 * row and updates {@code submittedAt} if an earlier note is discovered.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabReviewReconciler {

    private static final Logger log = LoggerFactory.getLogger(GitLabReviewReconciler.class);

    private static final long FNV_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    private final PullRequestReviewRepository reviewRepository;
    private final PullRequestRepository pullRequestRepository;
    private final ApplicationEventPublisher eventPublisher;

    private final PersonProcessingSuppression suppression;

    public GitLabReviewReconciler(
            PullRequestReviewRepository reviewRepository,
            PullRequestRepository pullRequestRepository,
            ApplicationEventPublisher eventPublisher,
            PersonProcessingSuppression suppression) {
        this.reviewRepository = reviewRepository;
        this.pullRequestRepository = pullRequestRepository;
        this.eventPublisher = eventPublisher;
        this.suppression = suppression;
    }

    /**
     * Whether the GitLab user {@code nativeId} is erased. The erasure moved their review rows off the derived keys, so
     * a replay would write a new row that names them again; it writes none (#6209).
     */
    private boolean erased(long providerId, long nativeId) {
        return suppression.isSuppressed(providerId, Long.toString(nativeId), null);
    }

    /**
     * The discussion on a diff line that one COMMENTED review stands for.
     *
     * @param globalId the GitLab Discussion GID (hex-hash string)
     * @param startedAt when its first note was created
     * @param reviewedCommit the head commit that the first note was written on, or {@code null} where it is unknown or
     *     the stored merge request is at another head than the event states: the review then has no version
     */
    public record Discussion(
            String globalId,
            @Nullable Instant startedAt,
            @Nullable String reviewedCommit) {}

    /**
     * Returns a {@link PullRequestReview} with state COMMENTED for the given
     * {@code (pr, author, discussion)} tuple, creating it when absent and shifting
     * {@code submittedAt} backwards when an earlier note is observed.
     *
     * @param pr the parent pull request
     * @param author the note author (must have a non-null native ID)
     * @param discussion the discussion that the author started
     * @param providerId the GitLab provider
     * @param ctx processing context for event emission (may be null during webhook paths)
     * @return the reconciled review, or {@code null} when inputs are invalid
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public @Nullable PullRequestReview findOrCreateCommentedReview(
            PullRequest pr, User author, Discussion discussion, Long providerId, @Nullable ProcessingContext ctx) {
        if (pr == null || author == null || author.getNativeId() == null || discussion.globalId() == null) {
            log.warn(
                    "Skipped COMMENTED review synthesis: prId={}, authorPresent={}, authorNativeIdPresent={}, discussionPresent={}",
                    pr != null ? pr.getId() : null,
                    author != null,
                    author != null && author.getNativeId() != null,
                    discussion.globalId() != null);
            return null;
        }

        // Parity with GitHub: a PR author replying on their own MR produces no Review entity.
        // A synthesised COMMENTED review would read as a review of someone else's work; the
        // author's notes stay discussion comments.
        if (pr.getAuthor() != null
                && pr.getAuthor().getId() != null
                && pr.getAuthor().getId().equals(author.getId())) {
            return null;
        }

        long authorId = author.getNativeId();
        if (erased(providerId, authorId)) return null;
        long reviewNativeId = generateCommentedReviewNativeId(discussion.globalId(), authorId);

        PullRequestReview existing = reviewRepository
                .findByNativeIdAndProviderId(reviewNativeId, providerId)
                .orElse(null);
        if (existing == null)
            return createReview(reviewNativeId, managedParent(pr), author, providerId, discussion, ctx);
        // A row under this key that is not this author's review of this merge request is a foreign key hit: no
        // update and no event, and no new row, whose key would collide (#6209).
        if (!ReviewAttribution.reviewOf(existing, author, pr, PullRequestReview.State.COMMENTED)) {
            log.warn("Skipped COMMENTED review: reason=foreignKeyHit, discussion={}", discussion.globalId());
            return null;
        }
        return updateReview(existing, discussion.startedAt(), ctx);
    }

    public static final String APPROVED_SYSTEM_NOTE = "approved this merge request";

    public static final String UNAPPROVED_SYSTEM_NOTE = "unapproved this merge request";
    public static final String REQUESTED_CHANGES_SYSTEM_NOTE = "requested changes";

    /**
     * One review-decision system note as GitLab wrote it.
     *
     * @param body the note's body
     * @param at when the note was written
     * @param globalId the note's GID ({@code gid://gitlab/Note/<id>}), the key of a CHANGES_REQUESTED row
     * @param live whether the note has just been written (a webhook), as opposed to a note replayed by
     *     the sync against the current record
     */
    public record SystemNote(String body, Instant at, String globalId, boolean live) {}

    /**
     * Records typed request-changes notes. Approval and withdrawal notes only invalidate readiness:
     * GitLab writes them asynchronously without the approval's act time, and their author may have acted again
     * (<a href="https://gitlab.com/gitlab-org/gitlab/-/blob/v19.4.1-ee/app/workers/merge_requests/create_approval_note_worker.rb">provider source</a>).
     * Current approvals belong to the native approval snapshot, not note replay.
     *
     * @return whether the note requires a new readiness read
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public boolean recordSystemNote(PullRequest pr, User author, SystemNote note, Long providerId) {
        Long authorNativeId = author.getNativeId();
        if (authorNativeId == null) {
            return false;
        }
        return switch (note.body().strip()) {
            case APPROVED_SYSTEM_NOTE, UNAPPROVED_SYSTEM_NOTE -> note.live();
            case REQUESTED_CHANGES_SYSTEM_NOTE -> {
                boolean recorded = changesRequestedReview(author, note.globalId(), providerId) != null;
                yield recordChangesRequested(pr, author, note.globalId(), note.at(), providerId) != null && !recorded;
            }
            default -> false;
        };
    }

    /** Whether a system note's body is one of the three review decisions. */
    public static boolean isReviewDecision(@Nullable String body) {
        if (body == null) return false;
        String stripped = body.strip();
        return APPROVED_SYSTEM_NOTE.equals(stripped)
                || UNAPPROVED_SYSTEM_NOTE.equals(stripped)
                || REQUESTED_CHANGES_SYSTEM_NOTE.equals(stripped);
    }

    /**
     * The system note "requested changes": one CHANGES_REQUESTED review by its author, at the time GitLab recorded
     * the note. Each such note is its own decision, so the row is keyed by the note, and a re-sync finds the row it
     * made before. The approval of the same person is GitLab's approval snapshot's to settle.
     */
    @Nullable
    PullRequestReview recordChangesRequested(
            PullRequest pr, User reviewer, String noteGlobalId, Instant requestedAt, Long providerId) {
        Long reviewerId = reviewer.getNativeId();
        if (reviewerId == null || providerId == null || erased(providerId, reviewerId)) {
            return null;
        }
        long nativeId = generateChangesRequestedNativeId(noteGlobalId, reviewerId);
        PullRequestReview existing = changesRequestedReview(reviewer, noteGlobalId, providerId);
        // A row under this key that is not this reviewer's request of this merge request is a foreign key hit: no
        // update, and no new row, whose key would collide (#6209). The caller's first lookup changes nothing.
        if (existing != null
                && !ReviewAttribution.reviewOf(existing, reviewer, pr, PullRequestReview.State.CHANGES_REQUESTED)) {
            log.warn("Skipped request-changes review: reason=foreignKeyHit, note={}", noteGlobalId);
            return null;
        }
        if (existing != null && requestedAt.equals(existing.getSubmittedAt())) {
            return existing;
        }
        PullRequest parent = managedParent(pr);
        PullRequestReview review = Optional.ofNullable(existing).orElseGet(() -> {
            PullRequestReview created = new PullRequestReview();
            created.setNativeId(nativeId);
            created.setProviderId(providerId);
            created.setState(PullRequestReview.State.CHANGES_REQUESTED);
            created.setHtmlUrl(parent.getHtmlUrl() != null ? parent.getHtmlUrl() : "");
            created.setCreatedAt(requestedAt);
            created.setAuthor(reviewer);
            created.setPullRequest(parent);
            return created;
        });
        review.setSubmittedAt(requestedAt);
        review.setUpdatedAt(Instant.now());
        PullRequestReview saved = reviewRepository.save(review);
        parent.addReview(saved);
        return saved;
    }

    private @Nullable PullRequestReview changesRequestedReview(User reviewer, String noteGlobalId, Long providerId) {
        if (reviewer.getNativeId() == null || providerId == null) {
            return null;
        }
        return reviewRepository
                .findByNativeIdAndProviderId(
                        generateChangesRequestedNativeId(noteGlobalId, reviewer.getNativeId()), providerId)
                .orElse(null);
    }

    private PullRequestReview updateReview(
            PullRequestReview existing, @Nullable Instant earliestNoteCreatedAt, @Nullable ProcessingContext ctx) {
        if (earliestNoteCreatedAt != null) {
            Instant currentSubmittedAt = existing.getSubmittedAt();
            if (currentSubmittedAt == null || earliestNoteCreatedAt.isBefore(currentSubmittedAt)) {
                existing.setSubmittedAt(earliestNoteCreatedAt);
                existing.setUpdatedAt(Instant.now());
                reviewRepository.save(existing);
            }
        }

        // Each workspace that monitors the project reports the review for its own activity.
        publishSubmitted(existing, ctx, true);
        return existing;
    }

    /**
     * One review is one submission: an edit of its note, a redelivery and each later sync report it again, also at a
     * newer head of the merge request.
     */
    private void publishSubmitted(PullRequestReview review, @Nullable ProcessingContext ctx, boolean repeated) {
        if (ctx == null) return;
        ScmEventPayload.ReviewData.from(review)
                .ifPresent(data -> eventPublisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(
                        data, EventContext.from(ctx).withSourceKey(ScmEventIdentity.submission(data.id())), repeated)));
    }

    private PullRequestReview createReview(
            long reviewNativeId,
            PullRequest pr,
            User author,
            Long providerId,
            Discussion discussion,
            @Nullable ProcessingContext ctx) {
        Instant submittedAt = discussion.startedAt() != null
                ? discussion.startedAt()
                : (pr.getUpdatedAt() != null ? pr.getUpdatedAt() : Instant.now());

        PullRequestReview review = new PullRequestReview();
        review.setNativeId(reviewNativeId);
        review.setProviderId(providerId);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setHtmlUrl(pr.getHtmlUrl() != null ? pr.getHtmlUrl() + "#discussion" : "");
        review.setSubmittedAt(submittedAt);
        review.setCreatedAt(submittedAt);
        review.setUpdatedAt(Instant.now());
        review.setAuthor(author);
        review.setPullRequest(pr);
        review.setCommitId(discussion.reviewedCommit());

        PullRequestReview saved = reviewRepository.save(review);
        pr.addReview(saved);

        publishSubmitted(saved, ctx, false);

        log.debug(
                "Created COMMENTED review from discussion: prId={}, authorId={}, nativeId={}",
                pr.getId(),
                author.getId(),
                reviewNativeId);
        return saved;
    }

    /** Sync passes parents whose loading transaction has ended; lazy relationships belong to this write. */
    private PullRequest managedParent(PullRequest parent) {
        return pullRequestRepository
                .findById(Objects.requireNonNull(parent.getId()))
                .orElseThrow(() -> new IllegalStateException("The reviewed merge request no longer exists"));
    }

    /**
     * Produces a deterministic positive Long native ID for a COMMENTED review.
     * <p>
     * Uses FNV-1a over {@code key + "|" + authorNativeId}. Collisions
     * with the bit-packed approval native IDs ({@code (mr<<32)|user}) are
     * astronomically unlikely because the two schemes occupy different hash spaces;
     * any collision would surface as a DB unique-constraint violation and is logged.
     */
    public static long generateCommentedReviewNativeId(String discussionGlobalId, long authorNativeId) {
        return deterministicNativeId(discussionGlobalId, authorNativeId);
    }

    /**
     * Hashes the system-note GID with a separate namespace from COMMENTED discussion reviews.
     */
    public static long generateChangesRequestedNativeId(String noteGlobalId, long authorNativeId) {
        return deterministicNativeId("requested-changes:" + noteGlobalId, authorNativeId);
    }

    private static long deterministicNativeId(String key, long authorNativeId) {
        long hash = FNV_OFFSET_BASIS;
        for (int i = 0; i < key.length(); i++) {
            hash ^= key.charAt(i);
            hash *= FNV_PRIME;
        }
        hash ^= '|';
        hash *= FNV_PRIME;
        long mixed = authorNativeId;
        for (int i = 0; i < 8; i++) {
            hash ^= (mixed & 0xFFL);
            hash *= FNV_PRIME;
            mixed >>>= 8;
        }
        return hash & Long.MAX_VALUE;
    }
}
