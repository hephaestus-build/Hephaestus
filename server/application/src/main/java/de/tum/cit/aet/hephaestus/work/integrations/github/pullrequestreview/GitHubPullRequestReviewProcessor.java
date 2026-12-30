package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview;

import de.tum.cit.aet.hephaestus.work.integrations.github.common.BaseGitHubProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubMisfiledWork;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.sync.ProviderStateVersion;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
    private final GitHubMisfiledWork misfiledWork;

    public GitHubPullRequestReviewProcessor(
            PullRequestReviewRepository reviewRepository,
            PullRequestRepository prRepository,
            UserRepository userRepository,
            GitHubUserProcessor gitHubUserProcessor,
            ApplicationEventPublisher eventPublisher,
            GitHubMisfiledWork misfiledWork) {
        super(userRepository, null, null, gitHubUserProcessor);
        this.reviewRepository = reviewRepository;
        this.prRepository = prRepository;
        this.eventPublisher = eventPublisher;
        this.misfiledWork = misfiledWork;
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

        // Use repository ID + PR number for lookup - these are stable across GraphQL and webhooks.
        // Do NOT use prDto.getDatabaseId() as the ID format may differ between API sources.
        PullRequest pr = prRepository
                .findForUpdateByRepositoryIdAndNumber(context.repository().getId(), prDto.number())
                .orElse(null);

        // A row filed under another repository holds the pull request's id; a stub here would collide with it.
        Long prId = prDto.getDatabaseId();
        if (pr == null && prId != null) {
            var relocation = misfiledWork.relocate(
                    Objects.requireNonNull(context.repository()),
                    Objects.requireNonNull(context.providerId(), "Review processing requires a provider"),
                    prId,
                    prDto.number(),
                    "PULL_REQUEST",
                    ScmItemEvents.PULL_REQUEST);
            if (relocation == GitHubMisfiledWork.Outcome.SKIPPED) return null;
            if (relocation == GitHubMisfiledWork.Outcome.MOVED)
                pr = prRepository
                        .findByRepositoryIdAndNumber(context.repository().getId(), prDto.number())
                        .orElse(null);
        }

        // If parent doesn't exist, create a minimal entity from webhook data
        if (pr == null) {
            pr = createMinimalPullRequest(prDto, context);
            if (pr == null) {
                log.warn(
                        "Skipped review processing: reason=failedToCreateParent, prNumber={}, reviewId={}",
                        prDto.number(),
                        dto.id());
                return null;
            }
        } else if (pr.getHeadRefOid() == null && !ProviderStateVersion.isOlder(prDto.updatedAt(), pr.getUpdatedAt())) {
            // A comment stored the pull request without its branches, and a review without them has no version. The
            // update time stays: if it is before this payload, an event or a sync with the time of the payload still
            // completes the row.
            setReviewedWork(pr, prDto);
            pr = prRepository.save(pr);
        }

        return processReviewInternal(dto, pr, context);
    }

    /** The work as the payload of its review states it: all of the work that the version of the review names. */
    private void setReviewedWork(PullRequest pr, GitHubPullRequestDTO dto) {
        // A trigger discards the words of an erased author, but this entity would carry them into the retained
        // evidence.
        if (!pr.isAuthoredTextErased()) {
            pr.setTitle(Objects.requireNonNullElse(sanitize(dto.title()), ""));
            pr.setBody(sanitize(dto.body()));
        }
        pr.setState(convertState(Objects.requireNonNullElse(dto.state(), "OPEN")));
        pr.observeNativeState(dto.state(), Instant.now());
        pr.setDraft(dto.isDraft());
        pr.setMerged(dto.isMerged());
        pr.setMergedAt(dto.mergedAt());
        pr.setClosedAt(dto.closedAt());
        if (dto.head() != null) {
            pr.setHeadRefName(dto.head().ref());
            pr.setHeadRefOid(dto.head().sha());
        }
        if (dto.base() != null) {
            pr.setBaseRefName(dto.base().ref());
            pr.setBaseRefOid(dto.base().sha());
        }
    }

    /**
     * Internal method that processes a review given a resolved parent PR.
     */
    private @Nullable PullRequestReview processReviewInternal(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto, PullRequest pr, @NonNull ProcessingContext context) {
        return reviewRepository
                .findByNativeIdAndProviderId(
                        Objects.requireNonNull(dto.id()), Objects.requireNonNull(context.providerId()))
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
                .findByNativeIdAndProviderId(reviewNativeId, Objects.requireNonNull(context.providerId()))
                .filter(review -> !review.isDismissed())
                .ifPresent(review -> {
                    review.setDismissed(true);
                    if (dismissedAt != null
                            && (review.getUpdatedAt() == null || dismissedAt.isAfter(review.getUpdatedAt()))) {
                        review.setUpdatedAt(dismissedAt);
                    }
                    review = reviewRepository.save(review);
                    ScmEventPayload.ReviewData.from(review)
                            .ifPresent(reviewData -> eventPublisher.publishEvent(
                                    new ScmDomainEvent.ReviewDismissed(reviewData, EventContext.from(context))));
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
        boolean wasSubmitted = review.getSubmittedAt() != null && review.getState() != PullRequestReview.State.PENDING;
        // A row with no author takes the payload's, before the words, so the item trigger sees an erased author in the
        // same write and keeps no words (#6208). A marked row takes none: the trigger discards it, so the event must
        // not name it.
        if (review.getAuthor() == null && !review.isAuthoredTextErased() && dto.author() != null) {
            User author = findOrCreateAuthor(dto.author(), Objects.requireNonNull(context.providerId()));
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
        if (dto.authorCanPushToRepository() != null) {
            review.setAuthorCanPushToRepository(dto.authorCanPushToRepository());
        }
        PullRequestReview saved = reviewRepository.save(review);
        ScmEventPayload.ReviewData.from(saved).ifPresent(reviewData -> {
            if (!wasSubmitted
                    && saved.getSubmittedAt() != null
                    && saved.getState() != PullRequestReview.State.PENDING) {
                eventPublisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(reviewData, EventContext.from(context)));
            } else {
                eventPublisher.publishEvent(new ScmDomainEvent.ReviewEdited(
                        reviewData, Set.of("body", "state"), EventContext.from(context)));
            }
        });
        log.debug("Updated review: reviewId={}", dto.id());
        return saved;
    }

    private PullRequestReview createReview(
            GitHubPullRequestReviewEventDTO.GitHubReviewDTO dto, PullRequest pr, @NonNull ProcessingContext context) {
        PullRequestReview review = new PullRequestReview();
        review.setNativeId(Objects.requireNonNull(dto.id()));
        review.setProviderId(Objects.requireNonNull(context.providerId()));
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
        review.setAuthorCanPushToRepository(dto.authorCanPushToRepository());

        if (dto.author() != null) {
            User author = findOrCreateAuthor(dto.author(), Objects.requireNonNull(context.providerId()));
            if (author != null) {
                review.setAuthor(author);
            }
        }

        PullRequestReview saved = reviewRepository.save(review);
        var reviewDataOpt = ScmEventPayload.ReviewData.from(saved);
        if (reviewDataOpt.isPresent()) {
            var reviewData = reviewDataOpt.get();
            log.debug(
                    "Publishing ReviewSubmitted event: reviewId={}, state={}, scopeId={}, authorId={}, repositoryId={}",
                    reviewData.id(),
                    reviewData.state(),
                    context.scopeId(),
                    reviewData.authorId(),
                    reviewData.repositoryId());
            eventPublisher.publishEvent(new ScmDomainEvent.ReviewSubmitted(reviewData, EventContext.from(context)));
        } else {
            log.warn(
                    "ReviewData.from() returned empty - no event published: reviewId={}, prId={}, prIsNull={}",
                    saved.getId(),
                    saved.getPullRequest() != null ? saved.getPullRequest().getId() : "null",
                    saved.getPullRequest() == null);
        }
        log.debug("Created review: reviewId={}", dto.id());
        return saved;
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

    // Private Helper Methods

    /**
     * Creates a minimal PullRequest entity from webhook data.
     * <p>
     * This method is called when a review webhook arrives before the parent PR exists.
     * We create a "stub" entity with the data available in the webhook payload. The full
     * entity will be populated later by the proper PR webhook or GraphQL sync.
     * <p>
     * <b>Hydration Strategy:</b> Stubs rely on natural hydration through:
     * <ol>
     *   <li>The pull_request webhook (typically arrives within seconds)</li>
     *   <li>The scheduled GraphQL sync (safety net for missed webhooks)</li>
     * </ol>
     *
     * @param dto the PR DTO from the webhook payload
     * @param context the processing context with repository information
     * @return the created PullRequest entity, or null if creation failed
     */
    @Nullable
    private PullRequest createMinimalPullRequest(GitHubPullRequestDTO dto, ProcessingContext context) {
        Repository repository = context.repository();
        if (repository == null) {
            log.warn("Cannot create parent PR: reason=noRepository, prId={}", dto.getDatabaseId());
            return null;
        }

        Long prId = dto.getDatabaseId();
        if (prId == null) {
            return null;
        }

        PullRequest pr = new PullRequest();
        pr.setNativeId(prId);
        pr.setProviderId(Objects.requireNonNull(context.providerId()));
        pr.setNumber(dto.number());
        pr.setHtmlUrl(dto.htmlUrl());
        pr.setCreatedAt(dto.createdAt());
        pr.setUpdatedAt(dto.updatedAt());
        pr.setLocked(dto.locked());
        // The payload of a review has no counts: PullRequest#countsKnown stays false until a sync or an event of the
        // pull request brings them.
        pr.setCommentsCount(dto.commentsCount());
        pr.setRepository(repository);
        pr.setLastSyncAt(Instant.now());

        setReviewedWork(pr, dto);

        // Link author
        if (dto.author() != null) {
            User author = findOrCreateAuthor(dto.author(), Objects.requireNonNull(context.providerId()));
            pr.setAuthor(author);
        }

        PullRequest saved = prRepository.save(pr);
        log.info(
                "Created stub PullRequest from review webhook (will be hydrated by PR webhook or sync): prId={}, prNumber={}, repoName={}",
                saved.getId(),
                saved.getNumber(),
                repository.getNameWithOwner());
        return saved;
    }

    /**
     * Converts a GitHub API state string to Issue.State enum.
     */
    private Issue.State convertState(String state) {
        if (state == null) {
            log.warn(
                    "PR state is null when creating stub from review webhook, defaulting to OPEN. This may indicate missing data in webhook payload.");
            return Issue.State.OPEN;
        }
        return switch (state.toUpperCase(Locale.ROOT)) {
            case "OPEN" -> Issue.State.OPEN;
            case "CLOSED" -> Issue.State.CLOSED;
            case "MERGED" -> Issue.State.MERGED;
            default -> {
                log.warn("Unknown PR state '{}' when creating stub from review webhook, defaulting to OPEN", state);
                yield Issue.State.OPEN;
            }
        };
    }
}
