package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * What a reader sees of a running review. A read and the stream beside it both ask {@link #admit}, so the stream never
 * says that something changed which the read does not show.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewLiveQueryService {
    private final ReviewRepository reviews;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository items;
    private final ReviewProgressRepository progress;
    private final ResultRepository results;
    private final ReviewContentStates contentStates;
    private final ContentAudienceGuard guard;
    private final StandingWorkspaceAccess access;
    private final PracticeVersions practices;
    private final FeedbackModeQuery feedbackModes;
    private final JsonMapper json;

    /** The read that a page follows. Each has its own rule on who sees what. */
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
        PRACTICES,
        PRACTICES_AND_COUNTS
    }

    /** What the reader may see now. {@code named} holds the practices of {@link Scope#OWN}. */
    private record Grant(Scope scope, Set<Long> named) {}

    /** What a stream knows of its reader's state. The revision and the grant say whether it can have changed. */
    public static final class Seen {
        private final long revision;
        private final Grant grant;
        private final String cursor;

        private Seen(long revision, Grant grant, String cursor) {
            this.revision = revision;
            this.grant = grant;
            this.cursor = cursor;
        }

        public String cursor() {
            return cursor;
        }
    }

    /**
     * The state for a read that the request already admitted to its route. Call it before the read takes anything else
     * but the review: a change that commits in between then has a newer cursor, and the stream reports it.
     *
     * @throws EntityNotFoundException for a review that this reader may not read, as for an unknown one
     */
    // A caller that answers without the review goes on with its own transaction.
    @Transactional(readOnly = true, noRollbackFor = EntityNotFoundException.class)
    public ReviewLiveDTO require(Reader reader) {
        var review = find(reader);
        return review.flatMap(found -> admit(reader, found).map(grant -> project(reader, found, grant)))
                .orElseThrow(() ->
                        new EntityNotFoundException("Review", reader.reviewId().toString()));
    }

    /**
     * Checks the reader of an open stream again, without a request. Empty once the reader may not read the review.
     * It returns {@code last} when neither the review nor what the reader may see of it has changed.
     */
    public Optional<Seen> check(Reader reader, @Nullable Seen last) {
        boolean admitted = reader.route() == Route.STAFF
                ? access.mayAdminister(reader.workspaceId(), reader.accountId())
                : access.isMember(reader.workspaceId(), reader.accountId());
        if (!admitted) return Optional.empty();
        // Before the state: a change that commits in between raises the revision, so the next check reads again.
        long revision =
                progress.findRevision(reader.workspaceId(), reader.reviewId()).orElse(0L);
        var review = find(reader);
        if (review.isEmpty()) return Optional.empty();
        return admit(reader, review.orElseThrow())
                .map(grant -> last != null && last.revision == revision && last.grant.equals(grant)
                        ? last
                        : new Seen(
                                revision,
                                grant,
                                project(reader, review.orElseThrow(), grant).cursor()));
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
        if (review.isTrialOfAnother(reader.accountId())) return Optional.empty();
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
        return grant(state == ReviewContentState.SHOWN ? Scope.PRACTICES_AND_COUNTS : Scope.STATUS);
    }

    private Optional<Grant> own(Reader reader, Review review) {
        if (!TeamAudience.shown(review)) return Optional.empty();
        long item = Objects.requireNonNull(reader.itemId());
        var named = review.getKind() == ReviewKind.ITEM ? named(reader, item) : Set.<Long>of();
        if (!named.isEmpty()
                || results.existsByWorkspaceIdAndReviewIdAndItemIdAndDeveloperId(
                        reader.workspaceId(), review.getId(), item, reader.accountId()))
            return Optional.of(new Grant(Scope.OWN, named));
        boolean requested = review.getKind() == ReviewKind.ITEM
                && review.getOrigin() == ReviewOrigin.REQUEST
                && Objects.equals(review.getRequestedById(), reader.accountId())
                && review.getItemId() == item;
        return requested ? grant(Scope.STATUS) : Optional.empty();
    }

    /** The practices that review the reader's work. One in feedback mode Off gives its person nothing. */
    private Set<Long> named(Reader reader, long item) {
        var naming = items.practicesNaming(reader.workspaceId(), reader.reviewId(), item, reader.accountId());
        if (naming.isEmpty()) return Set.of();
        var modes = feedbackModes.effectiveModes(reader.workspaceId(), naming);
        return naming.stream()
                .filter(practice -> modes.getOrDefault(practice, FeedbackMode.OFF) != FeedbackMode.OFF)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Optional<Grant> grant(Scope scope) {
        return Optional.of(new Grant(scope, Set.of()));
    }

    private ReviewLiveDTO project(Reader reader, Review review, Grant grant) {
        var state = new ReviewLiveDTO(
                "",
                review.getStatus(),
                review.isCancelRequested() && !review.getStatus().isTerminal(),
                grant.scope() == Scope.STATUS || grant.scope() == Scope.OWN ? null : review.getStopReason(),
                practices(review, grant));
        return new ReviewLiveDTO(
                cursor(reader, state), state.status(), state.stopping(), state.stopReason(), state.practices());
    }

    /**
     * The digest of what this reader sees, so each server gives the same one, and a change that the reader does not see
     * gives no new one.
     */
    private String cursor(Reader reader, ReviewLiveDTO state) {
        return ProvenanceDigest.sha256Hex(json.writeValueAsBytes(List.of(reader, state)));
    }

    private List<ReviewLivePracticeDTO> practices(Review review, Grant grant) {
        if (grant.scope() == Scope.STATUS) return List.of();
        long workspaceId = review.getWorkspaceId();
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId()).stream()
                .filter(row -> grant.scope() != Scope.OWN || grant.named().contains(row.getPracticeId()))
                .toList();
        if (rows.isEmpty()) return List.of();
        var slugs = practices.slugs(
                workspaceId, rows.stream().map(ReviewPractice::getPracticeId).collect(Collectors.toSet()));
        var versions = practices.versions(
                workspaceId,
                rows.stream()
                        .map(ReviewPractice::getPracticeVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        var ids = List.of(review.getId());
        // Staff see only RESULT_WITHHELD for a personal refusal. The person's own route stays scoped to their work.
        Map<Long, String> refusals = grant.scope() == Scope.OWN && review.getAudience() == ReviewAudience.PERSONAL
                ? Map.of()
                : items.candidateRefusals(workspaceId, ids, null).getOrDefault(review.getId(), Map.of());
        Map<Long, ReviewItemRepository.ReviewPracticeCounts> counts = grant.scope() == Scope.PRACTICES_AND_COUNTS
                ? items.practiceCounts(workspaceId, ids).stream()
                        .collect(Collectors.toMap(
                                ReviewItemRepository.ReviewPracticeCounts::getPracticeId, Function.identity()))
                : Map.of();
        return rows.stream()
                .map(row -> {
                    var count = counts.get(row.getPracticeId());
                    boolean counted = grant.scope() == Scope.PRACTICES_AND_COUNTS;
                    long listed = count == null ? 0 : count.getListed();
                    long pending = count == null ? 0 : count.getPending();
                    return new ReviewLivePracticeDTO(
                            Objects.requireNonNull(slugs.get(row.getPracticeId())),
                            name(row, versions),
                            row.getStatus(),
                            ReviewWithholdings.shownToStaff(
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
