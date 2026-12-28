package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewQueryService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.TeamReviewOutputRepository.Change;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.TeamReviewOutputRepository.PairResult;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewProblemChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReviewResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.Comparison;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamReviewObservations;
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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The observations and the comparison of a team review, as the content audience guard admits a reader to them (ADR
 * 0167 decision 3; REVIEWS-CONTRACT W1, W5 and W6). Each read asks the guard for the review. A reader who may read a
 * review reads each of its observations: the team boundary applies to the whole review.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamReviewOutputService {
    private final TeamReviewQueryService teamReviews;
    private final ReviewLiveQueryService live;
    private final TeamReviewOutputRepository output;
    private final ResultRepository results;
    private final ReviewResultQueryService presentation;
    private final ReviewContentStates contentStates;
    private final PracticeMeanings meanings;
    private final PracticeVersions versions;

    /**
     * One page of the review's observations, newest first. Once the reviewed version ended, or while a restriction
     * withholds its source, the observations are gone for every reader: 410, with no cause.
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
            UUID teamId,
            @Nullable String itemVersion,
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
        var review = found.orElseThrow();
        UUID team = Objects.requireNonNull(review.getAudienceTeamId(), "a readable team review has a team");
        if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty())
            return Optional.of(
                    new MemberPage(team, review.getItemVersion(), review.getStatus(), false, List.of(), null));
        var after = TimeUuidCursor.decode(cursor);
        if (!review.getStatus().isTerminal())
            return Optional.of(
                    new MemberPage(team, review.getItemVersion(), review.getStatus(), true, List.of(), null));
        var enabled = live.enabledForTeam(workspaceId, reviewId).toArray(Long[]::new);
        var rows = after == null
                ? output.findVisible(workspaceId, reviewId, enabled, size + 1)
                : output.findAfter(workspaceId, reviewId, enabled, after.at(), after.id(), size + 1);
        var page = rows.subList(0, Math.min(size, rows.size()));
        var ids = page.stream().map(PairResult::getResultId).toList();
        var loaded = results.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Result::getId, Function.identity()));
        var ordered = ids.stream().map(loaded::get).filter(Objects::nonNull).toList();
        // The version is read again after the rows: an end is permanent, so a version that ended during this read,
        // and whose rows the hourly job deleted, reads as gone, never as a short page.
        if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty())
            return Optional.of(
                    new MemberPage(team, review.getItemVersion(), review.getStatus(), false, List.of(), null));
        return Optional.of(new MemberPage(
                team,
                review.getItemVersion(),
                review.getStatus(),
                true,
                presentation.memberResults(workspaceId, ordered),
                rows.size() > size
                        ? new TimeUuidCursor(
                                        page.getLast().getRecordedAt(),
                                        page.getLast().getResultId())
                                .encode()
                        : null));
    }

    /**
     * The problem changes between the review and its baseline. Both reviews must be readable. An open review, a
     * repository review, an ended version or a baseline with no comparable results yields no problem changes.
     */
    @Transactional(readOnly = true)
    public ReviewComparisonDTO compare(long workspaceId, UUID reviewId, long accountId) {
        var review = teamReviews.readable(workspaceId, reviewId, accountId);
        var noBaseline = new ReviewComparisonDTO(reviewId, null, Comparison.NOT_COMPARABLE, List.of());
        if (!review.getStatus().isTerminal() || review.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION)
            return noBaseline;
        var baselineId = output.findBaseline(workspaceId, reviewId).orElse(null);
        if (baselineId == null) {
            if (!contentStates.unavailable(workspaceId, List.of(review)).isEmpty()) return noBaseline;
            return new ReviewComparisonDTO(reviewId, null, Comparison.FIRST_REVIEW, List.of());
        }
        var baseline =
                teamReviews.findReadable(workspaceId, baselineId, accountId).orElse(null);
        if (baseline == null) return noBaseline;
        var notComparable = new ReviewComparisonDTO(reviewId, baselineId, Comparison.NOT_COMPARABLE, List.of());
        // The state comes from the versions, never from missing rows: their results may already be deleted.
        if (!contentStates.unavailable(workspaceId, List.of(review, baseline)).isEmpty()) return notComparable;
        var current = observations(workspaceId, reviewId);
        var prior = observations(workspaceId, baselineId);
        if (current.isEmpty()) return notComparable;
        Map<UUID, UUID> comparablePrior = new HashMap<>();
        var currentResults = results.findByWorkspaceIdAndIdIn(workspaceId, current);
        var keys = meanings.keys(
                workspaceId, currentResults.stream().map(Result::getPracticeId).collect(Collectors.toSet()));
        for (var result : currentResults) {
            var version = result.getPracticeVersionId();
            if (version == null) continue;
            results.findRecordedComparable(workspaceId, result.getId(), keys.alike(Set.of(version)))
                    .filter(previous -> prior.contains(previous.getId())
                            && !previous.isMigratedHistory()
                            && previous.isAdmissibleProof())
                    .ifPresent(previous -> comparablePrior.put(result.getId(), previous.getId()));
        }
        if (comparablePrior.isEmpty()) return notComparable;
        var changes =
                output.findChanges(workspaceId, comparablePrior.keySet(), Set.copyOf(comparablePrior.values())).stream()
                        .filter(change -> change.getPriorResultId().equals(comparablePrior.get(change.getResultId())))
                        .toList();
        var problems = presentation.memberProblems(
                workspaceId,
                changes.stream().map(TeamReviewOutputService::problemOf).collect(Collectors.toUnmodifiableSet()));
        var sameCheck = versions.sameQuestion(
                workspaceId,
                changes.stream()
                        .filter(change -> ProblemBaselineState.ABSENT.name().equals(change.getComparison()))
                        .filter(change -> change.getCurrentVersion() != change.getPriorVersion())
                        .map(Change::getCurrentVersion)
                        .collect(Collectors.toSet()));
        var shown = new ArrayList<ReviewProblemChangeDTO>();
        for (var change : changes) {
            var problem = problems.get(problemOf(change));
            if (problem == null) continue;
            var state = ProblemBaselineState.valueOf(change.getComparison());
            boolean checkChanged = state == ProblemBaselineState.ABSENT
                    && (change.getMethodChanged()
                            || (change.getCurrentVersion() != change.getPriorVersion()
                                    && !sameCheck
                                            .getOrDefault(change.getCurrentVersion(), Set.of())
                                            .contains(change.getPriorVersion())));
            shown.add(new ReviewProblemChangeDTO(
                    state, problem, change.getProblemId() == null ? null : change.getPriorProblemId(), checkChanged));
        }
        // Read again after the rows, as the page does: a version that ended or work withheld during this read shows
        // no problem change.
        if (!contentStates.unavailable(workspaceId, List.of(review, baseline)).isEmpty()) return notComparable;
        return new ReviewComparisonDTO(
                reviewId,
                baselineId,
                comparablePrior.size() == current.size() ? Comparison.COMPARABLE : Comparison.MIXED,
                shown);
    }

    /** The problem that a change names: the baseline's for an absent problem, else the newer review's. */
    private static UUID problemOf(Change change) {
        return switch (ProblemBaselineState.valueOf(change.getComparison())) {
            case ABSENT -> Objects.requireNonNull(change.getPriorProblemId());
            case NEW, UNCHANGED, UPDATED -> Objects.requireNonNull(change.getProblemId());
        };
    }

    private Set<UUID> observations(long workspaceId, UUID reviewId) {
        return output
                .findVisible(
                        workspaceId,
                        reviewId,
                        live.enabledForTeam(workspaceId, reviewId).toArray(Long[]::new),
                        Integer.MAX_VALUE)
                .stream()
                .map(PairResult::getResultId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
