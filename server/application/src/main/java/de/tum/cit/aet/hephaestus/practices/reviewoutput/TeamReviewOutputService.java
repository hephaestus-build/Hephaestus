package de.tum.cit.aet.hephaestus.practices.reviewoutput;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReader;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.Change;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.TeamReviewOutputRepository.PairResult;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewComparisonDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewProblemChangeDTO;
import de.tum.cit.aet.hephaestus.practices.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.practices.spi.Comparison;
import de.tum.cit.aet.hephaestus.practices.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The observations and the comparison of a team review, as the content audience guard admits a reader to them (ADR
 * 0167 decision 3; REVIEWS-CONTRACT W1, W5 and W6). Each read asks the guard for the review. A reader who may read a
 * review reads each of its observations: reuse never crosses a team boundary.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamReviewOutputService {
    private final TeamReviewQueryService teamReviews;
    private final TeamReviewOutputRepository output;
    private final ResultRepository results;
    private final ReviewResultQueryService presentation;
    private final ReviewContentStates contentStates;

    /**
     * One page of the review's observations, newest first. Once the reviewed version ended, the observations are gone
     * for every reader: 410, with no cause.
     */
    @Transactional(readOnly = true)
    public CursorPageDTO<ReviewResultDTO> results(
            long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
        var page = page(workspaceId, reviewId, accountId, cursor, size)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        if (!page.evidenceAvailable())
            throw new ResponseStatusException(HttpStatus.GONE, "Evidence no longer available");
        return new CursorPageDTO<>(page.observations(), page.nextCursor());
    }

    /**
     * One guarded page of a team review's observations, which both the member route and the port
     * ({@code TeamReviewObservations}) serve. Empty for a review that the reader may not read, as for an unknown one.
     */
    public record MemberPage(
            ReviewStatus status,
            boolean evidenceAvailable,
            List<ReviewResultDTO> observations,
            @Nullable String nextCursor) {}

    /** Runs in the caller's transaction (the observations' route and the port). */
    public Optional<MemberPage> page(
            long workspaceId, UUID reviewId, long accountId, @Nullable String cursor, int size) {
        if (size < 1 || size > TeamReviewObservations.MAX_PAGE_SIZE)
            throw new IllegalArgumentException("A page holds 1 to 100 observations, not " + size);
        var found = teamReviews.findReadable(workspaceId, reviewId, accountId);
        if (found.isEmpty()) return Optional.empty();
        var readable = found.orElseThrow();
        var review = readable.review();
        if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty())
            return Optional.of(new MemberPage(review.getStatus(), false, List.of(), null));
        var after = ResultCursor.decode(cursor);
        var rows = after == null
                ? output.findFirst(workspaceId, reviewId, size + 1)
                : output.findAfter(workspaceId, reviewId, after.recordedAt(), after.resultId(), size + 1);
        var page = rows.subList(0, Math.min(size, rows.size()));
        var ids = page.stream().map(PairResult::getResultId).toList();
        var loaded = results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var ordered = ids.stream().map(loaded::get).filter(Objects::nonNull).toList();
        // The version is read again after the rows: an end is permanent, so a version that ended during this read,
        // and whose rows the hourly job deleted, reads as gone, never as a short page.
        if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty())
            return Optional.of(new MemberPage(review.getStatus(), false, List.of(), null));
        return Optional.of(new MemberPage(
                review.getStatus(),
                true,
                presentation.memberResults(workspaceId, ordered, purpose(readable.reader())),
                rows.size() > size ? ResultCursor.of(page.getLast()).encode() : null));
    }

    /**
     * The problem changes between the review and {@code baselineId}. The review must be one that the reader may read;
     * every other check reads not comparable, never a problem state: the baseline is another review than the review's
     * own, or one that the reader may not read; either version ended; the review is still open; or it reviewed a
     * repository, whose comparison waits for the setup-lineage contract.
     */
    @Transactional(readOnly = true)
    public ReviewComparisonDTO compare(long workspaceId, UUID reviewId, UUID baselineId, long accountId) {
        var readable = teamReviews
                .findReadable(workspaceId, reviewId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        var review = readable.review();
        var notComparable = new ReviewComparisonDTO(reviewId, baselineId, Comparison.NOT_COMPARABLE, List.of());
        if (!review.getStatus().isTerminal() || review.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION)
            return notComparable;
        if (!output.findBaseline(workspaceId, reviewId).map(baselineId::equals).orElse(false)) return notComparable;
        var baseline = teamReviews
                .findReadable(workspaceId, baselineId, accountId)
                .map(TeamReviewQueryService.ReadableReview::review)
                .orElse(null);
        // The state comes from the versions, never from missing rows: their results may already be
        // deleted.
        if (baseline == null
                || !contentStates
                        .unavailable(workspaceId, List.of(review, baseline))
                        .isEmpty()) return notComparable;
        var current = observations(workspaceId, reviewId);
        var prior = observations(workspaceId, baselineId);
        if (current.isEmpty()) return notComparable;
        Map<UUID, UUID> comparablePrior = new HashMap<>();
        for (var resultId : current)
            results.findPreviousComparable(workspaceId, resultId)
                    .filter(previous -> prior.contains(previous.getId())
                            && !previous.isMigratedHistory()
                            && previous.isAdmissibleProof())
                    .ifPresent(previous -> comparablePrior.put(resultId, previous.getId()));
        if (comparablePrior.isEmpty()) return notComparable;
        var changes =
                output.findChanges(workspaceId, comparablePrior.keySet(), Set.copyOf(comparablePrior.values())).stream()
                        .filter(change -> change.getPriorResultId().equals(comparablePrior.get(change.getResultId())))
                        .toList();
        var problems = presentation.memberProblems(
                workspaceId,
                changes.stream().map(TeamReviewOutputService::problemOf).collect(Collectors.toUnmodifiableSet()),
                purpose(readable.reader()));
        var shown = new ArrayList<ReviewProblemChangeDTO>();
        for (var change : changes) {
            var problem = problems.get(problemOf(change));
            if (problem == null) continue;
            var state = ProblemBaselineState.valueOf(change.getComparison());
            shown.add(new ReviewProblemChangeDTO(
                    state, problem, state == ProblemBaselineState.ABSENT ? null : change.getPriorProblemId()));
        }
        return new ReviewComparisonDTO(
                reviewId,
                baselineId,
                comparablePrior.size() == current.size() ? Comparison.COMPARABLE : Comparison.MIXED,
                shown);
    }

    private static SourceUsePurpose purpose(TeamReader reader) {
        return switch (reader) {
            case MEMBER -> SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
            case STAFF -> SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
        };
    }

    /** The problem that a change names: the baseline's for an absent problem, else the newer review's. */
    private static UUID problemOf(Change change) {
        return Objects.requireNonNull(
                change.getProblemId() != null ? change.getProblemId() : change.getPriorProblemId());
    }

    private Set<UUID> observations(long workspaceId, UUID reviewId) {
        return output.findFirst(workspaceId, reviewId, Integer.MAX_VALUE).stream()
                .map(PairResult::getResultId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** A position in a review's observations; clients hand it back and never read it. */
    record ResultCursor(Instant recordedAt, UUID resultId) {
        private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

        static ResultCursor of(PairResult row) {
            return new ResultCursor(row.getRecordedAt(), row.getResultId());
        }

        String encode() {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString((recordedAt + "|" + resultId).getBytes(StandardCharsets.UTF_8));
        }

        static @Nullable ResultCursor decode(@Nullable String cursor) {
            if (cursor == null) return null;
            try {
                var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", 2);
                if (parts.length != 2) throw invalid(null);
                var recordedAt = Instant.parse(parts[0]);
                // A time that PostgreSQL cannot hold is no position in the observations.
                if (recordedAt.isBefore(Instant.EPOCH) || recordedAt.isAfter(LATEST)) throw invalid(null);
                return new ResultCursor(recordedAt, UUID.fromString(parts[1]));
            } catch (IllegalArgumentException | DateTimeException e) {
                throw invalid(e);
            }
        }

        private static ResponseStatusException invalid(@Nullable Throwable cause) {
            return new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The cursor is not valid. Reload the list and try again.", cause);
        }
    }
}
