package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.TeamReviewOutputRepository.PairResult;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.PrivateReviewRequesters;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.MemberCaptures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A private review as the member who asked for it reads it, while they are a member of the workspace. Every other
 * account, an administrator too, gets the answer for a review that does not exist.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PrivateReviewReads {
    /** A private review has at most one result for each chosen practice. */
    private static final int MAX_RESULTS = 100;

    private final ReviewRepository reviews;
    private final PrivateReviewRequesters requesters;
    private final MemberCaptures captures;
    private final ItemIndexService items;
    private final TeamReviewOutputRepository output;
    private final ResultRepository results;
    private final ReviewResultQueryService presentation;
    private final ReviewContentStates contentStates;

    /**
     * @param capturedAt when the member sent the board; null once the version ended
     * @param observations newest first; empty once the version ended
     */
    public record PrivateReview(
            UUID reviewId,
            @Nullable UUID versionId,
            ReviewStatus status,
            @Nullable Instant capturedAt,
            List<PrivateObservation> observations) {}

    /** @param citations the elements of the captured version that the observation rests on, in citation order */
    public record PrivateObservation(ReviewResultDTO result, List<Citation> citations) {}

    /** @param label what the captured version calls the element; null when it holds no such element */
    public record Citation(String elementId, @Nullable String label) {}

    public record Latest(UUID reviewId, Instant requestedAt) {}

    @Transactional(readOnly = true)
    public Optional<PrivateReview> read(PersonAct act, long workspaceId, UUID reviewId) {
        long accountId = act.requireSelf();
        var found = reviews.findPrivate(workspaceId, reviewId, accountId);
        if (found.isEmpty() || !isCurrent(workspaceId, reviewId)) return Optional.empty();
        var review = found.get();
        var versionId = review.getItemVersion() == null ? null : UUID.fromString(review.getItemVersion());
        var version = versionId == null
                ? Optional.<MemberCaptures.Captured>empty()
                : captures.version(act, workspaceId, versionId);
        if (versionId == null || version.isEmpty() || ended(workspaceId, review))
            return Optional.of(new PrivateReview(reviewId, versionId, review.getStatus(), null, List.of()));
        var observations = observations(act, workspaceId, reviewId, versionId);
        // Read again after the rows: a version that ended during this read shows nothing, never a part.
        if (ended(workspaceId, review))
            return Optional.of(new PrivateReview(reviewId, versionId, review.getStatus(), null, List.of()));
        return Optional.of(new PrivateReview(
                reviewId, versionId, review.getStatus(), version.get().capturedAt(), observations));
    }

    /**
     * The review that the member asked for last of the board with this source key. An unknown key, another member's key
     * and a board without a review all answer empty.
     */
    @Transactional(readOnly = true)
    public Optional<Latest> latest(PersonAct act, long workspaceId, UUID sourceKey) {
        long accountId = act.requireSelf();
        return captures.workWithSource(act, workspaceId, sourceKey)
                .flatMap(workId -> items.findSource(workspaceId, ItemKind.CAPTURED_BOARD, workId))
                .flatMap(item -> reviews.findNewestPrivate(workspaceId, item.itemId(), accountId))
                .map(review -> new Latest(review.getId(), review.getCreatedAt()));
    }

    private List<PrivateObservation> observations(PersonAct act, long workspaceId, UUID reviewId, UUID versionId) {
        var ids = output.findFirst(workspaceId, reviewId, MAX_RESULTS).stream()
                .map(PairResult::getResultId)
                .toList();
        var loaded = results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var ordered = ids.stream().map(loaded::get).filter(Objects::nonNull).toList();
        var shown = presentation.memberResults(workspaceId, ordered);
        var elements = presentation.citedElements(
                workspaceId,
                shown.stream()
                        .filter(result -> !result.withheld())
                        .map(result -> loaded.get(result.id()))
                        .filter(Objects::nonNull)
                        .toList());
        Map<String, String> labels = captures.labels(
                act,
                workspaceId,
                versionId,
                elements.values().stream().flatMap(List::stream).distinct().toList());
        return shown.stream()
                .map(result -> new PrivateObservation(
                        result,
                        elements.getOrDefault(result.id(), List.of()).stream()
                                .map(element -> new Citation(element, labels.get(element)))
                                .toList()))
                .toList();
    }

    private boolean isCurrent(long workspaceId, UUID reviewId) {
        return requesters
                .requesterOf(workspaceId, reviewId)
                .filter(PrivateReviewRequesters.Requester::current)
                .isPresent();
    }

    private boolean ended(long workspaceId, Review review) {
        return !contentStates.unavailable(workspaceId, List.of(review)).isEmpty();
    }
}
