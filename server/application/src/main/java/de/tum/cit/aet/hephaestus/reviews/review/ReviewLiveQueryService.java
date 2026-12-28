package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What a reader sees of a running review. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewLiveQueryService {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository items;
    private final ReviewContentStates contentStates;
    private final ContentAudienceGuard guard;
    private final WorkReadAccess access;
    private final Practices practices;
    private final FeedbackModeQuery feedbackModes;

    /** The read of a review. Each has its own rule on who sees what. */
    public enum Route {
        /** An administrator's read of a review. */
        STAFF,
        /** A current team member's read of a review of the team's work. */
        TEAM,
        /** A person's read of the review of an item, about their own work. */
        OWN
    }

    /** One reader of one review. {@code itemId} is the item of {@link Route#OWN}, and null elsewhere. */
    public record Reader(
            Route route,
            long workspaceId,
            UUID reviewId,
            @Nullable Long itemId,
            long accountId) {}

    private enum Scope {
        STATUS,
        /** The practices that name the reader. The stop reason can come from another person's practice. */
        OWN,
        TEAM,
        PRACTICES,
        PRACTICES_AND_COUNTS
    }

    /** What the reader may see now. {@code named} holds the practices visible to a member. */
    private record Grant(Scope scope, Set<Long> named) {}

    /**
     * The state for a read that the request already admitted to its route.
     *
     * @throws EntityNotFoundException for a review that this reader may not read, as for an unknown one
     */
    // A caller that answers without the review goes on with its own transaction.
    @Transactional(readOnly = true, noRollbackFor = EntityNotFoundException.class)
    public ReviewLiveDTO require(Reader reader) {
        var review = find(reader);
        return review.flatMap(found -> admit(reader, found).map(grant -> project(found, grant)))
                .orElseThrow(() ->
                        new EntityNotFoundException("Review", reader.reviewId().toString()));
    }

    /**
     * Whether the reader may read the review's coverage: a private review never, a team review only through the guard,
     * and a trial with access to the repository of its work.
     */
    public boolean permitsCoverage(Review review, long readerAccountId) {
        if (!access.permitsInHistory(review, readerAccountId) || PrivateReviews.is(review)) return false;
        return review.getAudience() != ReviewAudience.TEAM
                || guard.mayReadReview(review.getWorkspaceId(), review.getId(), readerAccountId);
    }

    private Optional<Review> find(Reader reader) {
        return reviews.findByIdAndWorkspaceId(reader.reviewId(), reader.workspaceId());
    }

    private Optional<Grant> admit(Reader reader, Review review) {
        return switch (reader.route()) {
            case STAFF -> staff(reader, review);
            case TEAM -> team(reader, review);
            case OWN -> own(reader, review);
        };
    }

    private Optional<Grant> staff(Reader reader, Review review) {
        if (!access.permitsInHistory(review, reader.accountId())) return Optional.empty();
        var team = review.getAudienceTeamId();
        var teams = team != null && guard.mayReadReview(reader.workspaceId(), review.getId(), reader.accountId())
                ? Set.of(team)
                : Set.<UUID>of();
        var state = contentStates
                .forReader(reader.workspaceId(), List.of(review), new TeamContent(teams, Set.of()))
                .get(review.getId());
        if (state != ReviewContentState.SHOWN) return grant(Scope.STATUS);
        return grant(review.getAudience() == ReviewAudience.PERSONAL ? Scope.PRACTICES : Scope.PRACTICES_AND_COUNTS);
    }

    private Optional<Grant> team(Reader reader, Review review) {
        if (!guard.mayReadReview(reader.workspaceId(), review.getId(), reader.accountId())) return Optional.empty();
        var page = List.of(review);
        var state = contentStates
                .onMemberRoutes(reader.workspaceId(), page, contentStates.reviewedVersions(reader.workspaceId(), page))
                .get(review.getId());
        if (state != ReviewContentState.SHOWN) return grant(Scope.STATUS);
        return Optional.of(new Grant(Scope.TEAM, enabledForTeam(reader.workspaceId(), review.getId())));
    }

    /** The practices of the review that give feedback now. */
    public Set<Long> enabledForTeam(long workspaceId, UUID reviewId) {
        return enabled(
                workspaceId,
                assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId).stream()
                        .map(ReviewPractice::getPracticeId)
                        .toList());
    }

    private Optional<Grant> own(Reader reader, Review review) {
        if (!TeamAudience.shown(review) || review.getKind() != ReviewKind.ITEM) return Optional.empty();
        long item = Objects.requireNonNull(reader.itemId());
        var naming = items.practicesNaming(reader.workspaceId(), review.getId(), item, reader.accountId());
        if (!naming.isEmpty()) {
            var visible = enabled(reader.workspaceId(), naming);
            return visible.isEmpty() ? Optional.empty() : Optional.of(new Grant(Scope.OWN, visible));
        }
        boolean requested = review.getOrigin() == ReviewOrigin.REQUEST
                && Objects.equals(review.getRequestedById(), reader.accountId())
                && review.getItemId() == item;
        return requested ? grant(Scope.STATUS) : Optional.empty();
    }

    /** The observations of practices that give feedback now, from the caller's candidate rows. */
    public Set<UUID> enabledResultIds(long workspaceId, List<Result> candidates) {
        var practices = enabled(
                workspaceId,
                candidates.stream().map(Result::getPracticeId).distinct().toList());
        return candidates.stream()
                .filter(row -> row.getWorkspaceId() == workspaceId && practices.contains(row.getPracticeId()))
                .map(Result::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Those of the practices that give feedback now. */
    public Set<Long> enabled(long workspaceId, List<Long> naming) {
        if (naming.isEmpty()) return Set.of();
        var modes = feedbackModes.effectiveModes(workspaceId, naming);
        return naming.stream()
                .filter(practice -> modes.getOrDefault(practice, FeedbackMode.OFF) != FeedbackMode.OFF)
                .collect(Collectors.toUnmodifiableSet());
    }

    public record OwnState(ReviewLiveDTO live, Set<Long> practices) {}

    /** Use the same grant for progress and for observations, including those reused from an earlier review. */
    public OwnState requireOwn(long workspaceId, long itemId, UUID reviewId, long account) {
        var reader = new Reader(Route.OWN, workspaceId, reviewId, itemId, account);
        return find(reader)
                .flatMap(review ->
                        own(reader, review).map(grant -> new OwnState(project(review, grant), grant.named())))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
    }

    private static Optional<Grant> grant(Scope scope) {
        return Optional.of(new Grant(scope, Set.of()));
    }

    private ReviewLiveDTO project(Review review, Grant grant) {
        return new ReviewLiveDTO(
                review.getStatus(),
                review.isCancelRequested() && !review.getStatus().isTerminal(),
                grant.scope() == Scope.STATUS || grant.scope() == Scope.OWN || grant.scope() == Scope.TEAM
                        ? null
                        : review.getStopReason(),
                practices(review, grant));
    }

    private List<ReviewLivePracticeDTO> practices(Review review, Grant grant) {
        if (grant.scope() == Scope.STATUS) return List.of();
        long workspaceId = review.getWorkspaceId();
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId()).stream()
                .filter(row -> (grant.scope() != Scope.OWN && grant.scope() != Scope.TEAM)
                        || grant.named().contains(row.getPracticeId()))
                .toList();
        if (rows.isEmpty()) return List.of();
        var slugs = practices.practices(
                workspaceId, rows.stream().map(ReviewPractice::getPracticeId).collect(Collectors.toSet()));
        var versions = practices.versions(
                workspaceId,
                rows.stream()
                        .map(ReviewPractice::getPracticeVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        var ids = List.of(review.getId());
        boolean progressOnly =
                grant.scope() == Scope.TEAM && !review.getStatus().isTerminal();
        // Staff see only RESULT_WITHHELD for a personal refusal. The person's own route stays scoped to their work.
        Map<Long, String> refusals =
                progressOnly || (grant.scope() == Scope.OWN && review.getAudience() == ReviewAudience.PERSONAL)
                        ? Map.of()
                        : items.candidateRefusals(workspaceId, ids, null).getOrDefault(review.getId(), Map.of());
        var counts = items.practiceCounts(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        ReviewItemRepository.ReviewPracticeCounts::getPracticeId, Function.identity()));
        return rows.stream()
                .map(row -> {
                    var count = counts.get(row.getPracticeId());
                    boolean counted = grant.scope() == Scope.PRACTICES_AND_COUNTS;
                    long listed = count == null ? 0 : count.getListed();
                    var stage = ReviewPracticeSummaries.stage(review, row, count);
                    // Every item of an ended practice is finished, whether a result waits for it or not.
                    long pending =
                            count == null || stage == ReviewPracticeStage.RESULT_PENDING ? 0 : count.getPending();
                    return new ReviewLivePracticeDTO(
                            Objects.requireNonNull(slugs.get(row.getPracticeId()))
                                    .slug(),
                            name(row, versions),
                            stage,
                            progressOnly
                                    ? null
                                    : ReviewWithholdings.shownToStaff(
                                            review.getAudience(), row.shownReason(refusals.get(row.getPracticeId()))),
                            counted ? Math.toIntExact(listed) : null,
                            counted ? Math.toIntExact(listed - pending) : null);
                })
                .toList();
    }

    /** The name in the version that the review reads, as the read beside it names the practice. */
    private static String name(ReviewPractice row, Map<Long, VersionFacts> versions) {
        var id = row.getPracticeVersionId();
        var version = id == null ? null : versions.get(id);
        return version == null || version.practiceId() != row.getPracticeId() || version.title() == null
                ? "Unknown practice version"
                : version.title();
    }
}
