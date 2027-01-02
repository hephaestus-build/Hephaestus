package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLiveDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewLivePracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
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
    private final ReviewWorkflowNames workflows;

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
        /** The Workflows. A person does not read why the review as a whole stopped. */
        OWN,
        STAFF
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
        return review.flatMap(found -> admit(reader, found).map(scope -> project(found, scope)))
                .orElseThrow(() ->
                        new EntityNotFoundException("Review", reader.reviewId().toString()));
    }

    private Optional<Review> find(Reader reader) {
        return reviews.findByIdAndWorkspaceId(reader.reviewId(), reader.workspaceId());
    }

    private Optional<Scope> admit(Reader reader, Review review) {
        return switch (reader.route()) {
            case STAFF -> staff(reader, review);
            case OWN -> own(reader, review);
        };
    }

    private Optional<Scope> staff(Reader reader, Review review) {
        if (!access.permitsInHistory(review, reader.accountId())) return Optional.empty();
        return Optional.of(BoardReviews.shown(review) ? Scope.STAFF : Scope.STATUS);
    }

    private Optional<Scope> own(Reader reader, Review review) {
        if (!BoardReviews.shown(review)
                || review.getKind() != ReviewKind.ITEM
                || !Objects.equals(review.getItemId(), reader.itemId())) return Optional.empty();
        if (items.people(reader.workspaceId(), review.getId()).contains(reader.accountId()))
            return Optional.of(Scope.OWN);
        boolean requested = review.getOrigin() == ReviewOrigin.REQUEST
                && Objects.equals(review.getRequestedById(), reader.accountId());
        return requested ? Optional.of(Scope.STATUS) : Optional.empty();
    }

    /** @param involved whether the review is about the work of the reader, and not only requested by them */
    @NamedInterface(name = "run-records", propagate = false)
    public record OwnState(ReviewLiveDTO live, boolean involved) {}

    /** The state of a review for a person who is in it or who requested it. */
    public OwnState requireOwn(long workspaceId, long itemId, UUID reviewId, long account) {
        var reader = new Reader(Route.OWN, workspaceId, reviewId, itemId, account);
        return find(reader)
                .flatMap(review ->
                        own(reader, review).map(scope -> new OwnState(project(review, scope), scope == Scope.OWN)))
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
    }

    private ReviewLiveDTO project(Review review, Scope scope) {
        return new ReviewLiveDTO(
                review.getStatus(),
                review.isCancelRequested() && !review.getStatus().isTerminal(),
                scope == Scope.STAFF ? review.getStopReason() : null,
                scope == Scope.STATUS ? List.of() : workflows.of(review, scope == Scope.OWN),
                scope == Scope.STAFF && review.getKind() == ReviewKind.TRIAL ? tried(review) : List.of());
    }

    private List<ReviewLivePracticeDTO> tried(Review review) {
        long workspaceId = review.getWorkspaceId();
        var rows = assignments.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, review.getId());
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
        var refusals = items.candidateRefusals(workspaceId, ids, null).getOrDefault(review.getId(), Map.of());
        var counts = items.practiceCounts(workspaceId, ids).stream()
                .collect(Collectors.toMap(
                        ReviewItemRepository.ReviewPracticeCounts::getPracticeId, Function.identity()));
        return rows.stream()
                .map(row -> {
                    var count = counts.get(row.getPracticeId());
                    long listed = count == null ? 0 : count.getListed();
                    long pending = count == null ? 0 : count.getPending();
                    return new ReviewLivePracticeDTO(
                            Objects.requireNonNull(slugs.get(row.getPracticeId()))
                                    .slug(),
                            name(row, versions),
                            ReviewPracticeSummaries.stage(row, count),
                            row.shownReason(refusals.get(row.getPracticeId())),
                            Math.toIntExact(listed),
                            Math.toIntExact(listed - pending));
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
