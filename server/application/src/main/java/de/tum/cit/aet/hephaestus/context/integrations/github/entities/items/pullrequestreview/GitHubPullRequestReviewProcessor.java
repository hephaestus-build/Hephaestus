package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.events.GitHubPayloads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestParents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitHub pull request reviews.
 * <p>
 * This service handles the conversion of GitHubReviewDTO to PullRequestReview entities,
 * persists them, and publishes appropriate domain events.
 * <p>
 * <b>Design Principles:</b>
 * <ul>
 * <li>Single processing path for all data sources (sync and webhooks)</li>
 * <li>Idempotent operations via upsert pattern</li>
 * <li>Domain events published for reactive feature development</li>
 * <li>Works exclusively with DTOs for complete field coverage</li>
 * </ul>
 */
@Service
public class GitHubPullRequestReviewProcessor extends BaseGitHubProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitHubPullRequestReviewProcessor.class);

    private final PullRequestReviewRepository reviewRepository;
    private final PullRequestRepository prRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final GitHubPullRequestParents pullRequestParents;

    public GitHubPullRequestReviewProcessor(
            PullRequestReviewRepository reviewRepository,
            PullRequestRepository prRepository,
            ProviderUserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubPullRequestParents pullRequestParents) {
        super(userRepository, null, null, gitHubUserProcessor);
        this.reviewRepository = reviewRepository;
        this.prRepository = prRepository;
        this.eventPublisher = eventPublisher;
        this.pullRequestParents = pullRequestParents;
    }

    /**
     * Process a GitHub review DTO and persist it as a PullRequestReview entity.
     * <p>
     * This overload requires the parent PR to already exist in the database.
     * For webhook processing where the parent might not exist, use
     * {@link #processWithParentCreation(GitHubPullRequestReviewEventDTO.GitHubReviewDTO, GitHubPullRequestDTO, ProcessingContext)} instead.
     *
     * @param dto the GitHub review DTO
     * @param prId the database ID of the pull request this review belongs to
     * @param context processing context with scope information
     * @return the persisted PullRequestReview entity, or null if processing failed
     */
    @Transactional
    public @Nullable PullRequestReview process(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto, Long prId, @NonNull ProcessingContext context) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped review processing: reason=nullOrMissingId");
            return null;
        }

        PullRequest pr = prRepository.findById(prId).orElse(null);
        if (pr == null) {
            log.warn("Skipped review processing: reason=prNotFound, prId={}, reviewId={}", prId, dto.id());
            return null;
        }

        return processReviewInternal(dto, pr, context);
    }

    /**
     * Process a GitHub review DTO and persist it as a PullRequestReview entity,
     * creating a minimal parent PR entity if it doesn't exist.
     * <p>
     * This method solves the message ordering problem where review webhooks arrive
     * before the parent PR webhook. Instead of failing and retrying, we create
     * a minimal parent entity from the webhook's embedded PR data. The full entity
     * will be updated later when the proper PR webhook arrives or during GraphQL sync.
     * <p>
     * <b>Why this approach?</b>
     * <ul>
     *   <li>GitHub sends pull_request_review events with embedded PR data</li>
     *   <li>The webhook includes PR id, number, title, body, state, etc.</li>
     *   <li>Creating a stub entity is better than losing data or retrying indefinitely</li>
     *   <li>The stub will be hydrated by the PR webhook or scheduled sync</li>
     * </ul>
     *
     * @param dto the GitHub review DTO
     * @param prDto the GitHub PR DTO from the webhook (contains parent entity data)
     * @param context processing context with scope information
     * @return the persisted PullRequestReview entity, or null if processing failed
     */
    @Transactional
    public @Nullable PullRequestReview processWithParentCreation(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto,
            GitHubPullRequestDTO prDto,
            @NonNull ProcessingContext context) {
        if (dto == null || dto.id() == null) {
            log.warn("Skipped review processing: reason=nullOrMissingId");
            return null;
        }

        if (context.repository() == null) {
            log.warn("Skipped review processing: reason=missingRepository, reviewId={}", dto.id());
            return null;
        }

        PullRequest pr = pullRequestParents.store(prDto, context);
        if (pr == null) {
            log.warn("Skipped review processing: reason=noParent, prNumber={}, reviewId={}", prDto.number(), dto.id());
            return null;
        }

        return processReviewInternal(dto, pr, context);
    }

    /**
     * Internal method that processes a review given a resolved parent PR.
     */
    private @Nullable PullRequestReview processReviewInternal(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto, PullRequest pr, @NonNull ProcessingContext context) {
        return reviewRepository
                .findByNativeIdAndServerId(Objects.requireNonNull(dto.id()), Objects.requireNonNull(context.serverId()))
                .map(review -> updateReview(review, dto, context))
                .orElseGet(() -> createReview(dto, pr, context));
    }

    /**
     * Process a review dismissal. A dismissal is final, so a redelivered one changes nothing.
     *
     * @param reviewNativeId the native ID of the review to dismiss
     * @param dismissedAt the review's {@code updated_at} in the dismissal payload, which orders later payloads
     * @param context processing context with scope information
     */
    @Transactional
    public void processDismissed(
            Long reviewNativeId, @Nullable Instant dismissedAt, @NonNull ProcessingContext context) {
        reviewRepository
                .findByNativeIdAndServerId(reviewNativeId, Objects.requireNonNull(context.serverId()))
                .filter(review -> !review.isDismissed())
                .ifPresent(review -> {
                    review.setDismissed(true);
                    if (dismissedAt != null
                            && (review.getUpdatedAt() == null || dismissedAt.isAfter(review.getUpdatedAt()))) {
                        review.setUpdatedAt(dismissedAt);
                    }
                    dismissed(reviewRepository.save(review), context);
                    log.debug("Dismissed review: nativeId={}", reviewNativeId);
                });
    }

    private PullRequestReview updateReview(
            PullRequestReview review,
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto,
            @NonNull ProcessingContext context) {
        // An older payload would restore an older review, also one dismissed since (sync-lifecycle.mdx).
        if (review.getUpdatedAt() != null
                && dto.updatedAt() != null
                && dto.updatedAt().isBefore(review.getUpdatedAt())) {
            log.debug("Skipped stale review update: reviewId={}", dto.id());
            return review;
        }
        boolean wasDismissed = review.isDismissed();
        boolean wasSubmitted = review.getSubmittedAt() != null && review.getState() != PullRequestReview.State.PENDING;
        // Replaying the submission must not restore text edited since or undo a dismissal.
        if (wasSubmitted && "submitted".equals(context.webhookAction())) {
            if (!review.isDismissed()
                    && Objects.equals(dto.submittedAt(), review.getSubmittedAt())
                    && Objects.equals(dto.commitId(), review.getCommitId())
                    && Objects.equals(dto.body(), review.getBody())) {
                GitHubPayloads.reviewData(review)
                        .ifPresent(data ->
                                eventPublisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(data, context.event())));
            }
            return review;
        }
        // A row with no author takes the payload's, before the words, so the item trigger sees an erased author in the
        // same write and keeps no words (#6208). A marked row takes none: the trigger discards it, so the event must
        // not name it.
        if (review.getAuthor() == null && !review.isAuthoredTextErased() && dto.author() != null) {
            ProviderUser author = findOrCreateAuthor(dto.author(), Objects.requireNonNull(context.serverId()));
            if (author != null) review.setAuthor(author);
        }
        review.setBody(dto.body());
        if (dto.submittedAt() != null) review.setSubmittedAt(dto.submittedAt());
        if (dto.state() != null) {
            PullRequestReview.State newState = mapState(Objects.requireNonNullElse(dto.state(), "COMMENTED"));
            if (newState == PullRequestReview.State.DISMISSED) {
                // Don't overwrite original state, just mark as dismissed.
                // The original state (e.g., APPROVED) should be preserved.
                review.setDismissed(true);
                // Only set state to DISMISSED if we don't have an original state
                if (review.getState() == null) {
                    review.setState(newState);
                }
            } else {
                review.setState(newState);
                review.setDismissed(false);
            }
        }
        if (dto.commitId() != null) {
            review.setCommitId(dto.commitId());
        }
        if (dto.updatedAt() != null) {
            review.setUpdatedAt(dto.updatedAt());
        }
        PullRequestReview saved = reviewRepository.save(review);
        if ((!wasSubmitted || (context.isSync() && !saved.isDismissed()))
                && saved.getSubmittedAt() != null
                && saved.getState() != PullRequestReview.State.PENDING) {
            GitHubPayloads.reviewData(saved)
                    .ifPresent(reviewData -> eventPublisher.publishEvent(
                            new ScmDomainEvent.ReviewSubmitted(reviewData, context.event())));
        }
        if (!wasDismissed && saved.isDismissed()) dismissed(saved, context);
        log.debug("Updated review: reviewId={}", dto.id());
        return saved;
    }

    private PullRequestReview createReview(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto, PullRequest pr, @NonNull ProcessingContext context) {
        PullRequestReview review = new PullRequestReview();
        review.setNativeId(Objects.requireNonNull(dto.id()));
        review.setServerId(Objects.requireNonNull(context.serverId()));
        review.setBody(dto.body());
        PullRequestReview.State newState = mapState(Objects.requireNonNullElse(dto.state(), "COMMENTED"));
        if (newState == PullRequestReview.State.DISMISSED) {
            // A dismissed review capture does not reveal its original state.
            review.setState(newState);
            review.setDismissed(true);
        } else {
            review.setState(newState);
            review.setDismissed(false);
        }
        review.setSubmittedAt(dto.submittedAt());
        review.setHtmlUrl(dto.htmlUrl() != null ? dto.htmlUrl() : "");
        review.setPullRequest(pr);
        review.setCommitId(dto.commitId());
        review.setCreatedAt(dto.createdAt());
        review.setUpdatedAt(dto.updatedAt());

        if (dto.author() != null) {
            ProviderUser author = findOrCreateAuthor(dto.author(), Objects.requireNonNull(context.serverId()));
            if (author != null) {
                review.setAuthor(author);
            }
        }

        PullRequestReview saved = reviewRepository.save(review);
        var reviewDataOpt = GitHubPayloads.reviewData(saved);
        if (reviewDataOpt.isPresent()) {
            var reviewData = reviewDataOpt.get();
            log.debug(
                    "Publishing ReviewSubmitted event: reviewId={}, state={}, scopeId={}, authorId={}, repositoryId={}",
                    reviewData.id(),
                    reviewData.state(),
                    context.scopeId(),
                    reviewData.authorId(),
                    reviewData.repositoryId());
            eventPublisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(reviewData, context.event()));
        } else {
            log.warn(
                    "GitHubPayloads.reviewData() returned empty - no event published: reviewId={}, prId={}, prIsNull={}",
                    saved.getId(),
                    saved.getPullRequest() != null ? saved.getPullRequest().getId() : "null",
                    saved.getPullRequest() == null);
        }
        if (saved.isDismissed()) dismissed(saved, context);
        log.debug("Created review: reviewId={}", dto.id());
        return saved;
    }

    private void dismissed(PullRequestReview review, ProcessingContext context) {
        GitHubPayloads.reviewData(review)
                .ifPresent(
                        data -> eventPublisher.publishEvent(new ScmDomainEvent.ReviewDismissed(data, context.event())));
    }

    private PullRequestReview.State mapState(String state) {
        if (state == null) {
            log.warn(
                    "Review state is null, using UNKNOWN. This may indicate missing data in webhook or GraphQL response.");
            return PullRequestReview.State.UNKNOWN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "APPROVED" -> PullRequestReview.State.APPROVED;
            case "CHANGES_REQUESTED" -> PullRequestReview.State.CHANGES_REQUESTED;
            case "COMMENTED" -> PullRequestReview.State.COMMENTED;
            case "PENDING" -> PullRequestReview.State.PENDING;
            case "DISMISSED" -> PullRequestReview.State.DISMISSED;
            default -> {
                log.warn("Unknown review state '{}', using UNKNOWN", state);
                yield PullRequestReview.State.UNKNOWN;
            }
        };
    }
}
