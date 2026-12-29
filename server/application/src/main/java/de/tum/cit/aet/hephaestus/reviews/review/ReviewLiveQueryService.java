package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.ArrayList;
import java.util.HashMap;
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
    private final WorkReadAccess access;
    private final Practices practices;
    private final FeedbackModeQuery feedbackModes;
    private final WorkResultAccess authors;
    private final ResultRepository results;
    private final EvidenceAuthorization evidence;

    /** The read of a review. Each has its own rule on who sees what. */
    public enum Route {
        /** An administrator's read of a review. */
        STAFF,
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

    /** What the reader may see now. {@code named} holds the practices visible to a member. */
    private record Grant(Scope scope, Set<Long> named, List<Result> work) {
        Grant(Scope scope, Set<Long> named) {
            this(scope, named, List.of());
        }
    }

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

    private Optional<Review> find(Reader reader) {
        return reviews.findByIdAndWorkspaceId(reader.reviewId(), reader.workspaceId());
    }

    private Optional<Grant> admit(Reader reader, Review review) {
        return switch (reader.route()) {
            case STAFF -> staff(reader, review);
            case OWN -> own(reader, review);
        };
    }

    private Optional<Grant> staff(Reader reader, Review review) {
        if (!access.permitsInHistory(review, reader.accountId())) return Optional.empty();
        if (!BoardAudience.shown(review)) return grant(Scope.STATUS);
        return grant(review.getAudience() == ReviewAudience.PERSONAL ? Scope.PRACTICES : Scope.PRACTICES_AND_COUNTS);
    }

    private Optional<Grant> own(Reader reader, Review review) {
        if (!BoardAudience.shown(review) || review.getKind() != ReviewKind.ITEM) return Optional.empty();
        long item = Objects.requireNonNull(reader.itemId());
        var naming =
                new ArrayList<>(items.practicesNaming(reader.workspaceId(), review.getId(), item, reader.accountId()));
        var work = workResults(reader.workspaceId(), review, item, reader.accountId());
        work.forEach(result -> naming.add(result.getPracticeId()));
        if (!naming.isEmpty()) {
            var visible = enabled(reader.workspaceId(), naming);
            return visible.isEmpty() ? Optional.empty() : Optional.of(new Grant(Scope.OWN, visible, work));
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

    /** The author grant is for a result, never for every person on the same practice. */
    public List<Result> workResults(long workspaceId, Review review, long itemId, long account) {
        if (review.getWorkspaceId() != workspaceId
                || review.getItemId() != itemId
                || review.getKind() != ReviewKind.ITEM
                || review.getOrigin() == ReviewOrigin.TRIAL
                || !BoardAudience.shown(review)
                || !review.getStatus().isTerminal()) return List.of();
        var enabled = enabled(
                workspaceId,
                assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId()).stream()
                        .map(ReviewPractice::getPracticeId)
                        .toList());
        if (enabled.isEmpty()) return List.of();
        var candidates =
                results.ownItemAnswers(workspaceId, review.getId(), itemId, null, enabled.toArray(Long[]::new));
        return permittedWork(workspaceId, account, candidates);
    }

    /** The work page selects a single item. The personal review list starts with the linked provider identities. */
    public List<Result> workHistory(long workspaceId, long account, @Nullable Long itemId) {
        var possible = itemId == null ? authors.possibleItems(workspaceId, account) : new Long[] {itemId};
        if (possible.length == 0) return List.of();
        var rows = results.workHistoryCandidates(workspaceId, possible);
        var visible = enabledResultIds(workspaceId, rows);
        return permittedWork(
                workspaceId,
                account,
                rows.stream().filter(row -> visible.contains(row.getId())).toList());
    }

    private List<Result> permittedWork(long workspaceId, long account, List<Result> rows) {
        var verified = new HashMap<Long, Boolean>();
        var candidates = rows.stream()
                .filter(row -> row.getWorkspaceId() == workspaceId && row.getDeveloperId() == null)
                .filter(row ->
                        verified.computeIfAbsent(row.getItemId(), id -> authors.isAuthor(workspaceId, id, account)))
                .toList();
        if (candidates.isEmpty()) return List.of();
        var permitted = evidence.permitsAll(
                workspaceId,
                candidates.stream().map(Result::facts).toList(),
                SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        return candidates.stream()
                .filter(result -> permitted.contains(result.getId()))
                .toList();
    }

    public record OwnState(ReviewLiveDTO live, Set<Long> practices, List<Result> work) {}

    /** Use the same grant for progress and for observations, including those reused from an earlier review. */
    public OwnState requireOwn(long workspaceId, long itemId, UUID reviewId, long account) {
        var reader = new Reader(Route.OWN, workspaceId, reviewId, itemId, account);
        return find(reader)
                .flatMap(review -> own(reader, review)
                        .map(grant -> new OwnState(project(review, grant), grant.named(), grant.work())))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
    }

    private static Optional<Grant> grant(Scope scope) {
        return Optional.of(new Grant(scope, Set.of()));
    }

    private ReviewLiveDTO project(Review review, Grant grant) {
        return new ReviewLiveDTO(
                review.getStatus(),
                review.isCancelRequested() && !review.getStatus().isTerminal(),
                grant.scope() == Scope.STATUS || grant.scope() == Scope.OWN ? null : review.getStopReason(),
                practices(review, grant));
    }

    private List<ReviewLivePracticeDTO> practices(Review review, Grant grant) {
        if (grant.scope() == Scope.STATUS) return List.of();
        long workspaceId = review.getWorkspaceId();
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId()).stream()
                .filter(row -> grant.scope() != Scope.OWN || grant.named().contains(row.getPracticeId()))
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
        // Staff see only RESULT_WITHHELD for a personal refusal. The person's own route stays scoped to their work.
        Map<Long, String> refusals = grant.scope() == Scope.OWN && review.getAudience() == ReviewAudience.PERSONAL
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
