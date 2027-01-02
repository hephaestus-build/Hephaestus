package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedCheckSnapshot;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.AdmittedProblemSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SealedReviewReadsService implements SealedReviewReads {
    private final CheckRepository checks;
    private final CheckProofMapper proof;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final ProblemRepository problems;
    private final Practices practices;
    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;

    @Override
    @Transactional(readOnly = true)
    public List<SealedBoardCheck> forBoard(long workspaceId, long boardId, UUID reviewId) {
        var item = item(workspaceId, boardId);
        return item == null ? List.of() : readForBoard(workspaceId, boardId, item, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreviousBoardReview> previousForBoard(long workspaceId, long boardId, UUID reviewId) {
        var item = item(workspaceId, boardId);
        if (item == null) return Optional.empty();
        return checks.findPreviousBoardReview(workspaceId, item, reviewId).flatMap(previous -> {
            var rows = readForBoard(workspaceId, boardId, item, previous);
            return rows.isEmpty() ? Optional.empty() : Optional.of(new PreviousBoardReview(previous, rows));
        });
    }

    private @Nullable Long item(long workspaceId, long boardId) {
        return items.findSubmission(workspaceId, ItemKind.CAPTURED_BOARD, boardId)
                .map(ItemRef::itemId)
                .orElse(null);
    }

    /** The read of {@link #forBoard} and of {@link #previousForBoard}. */
    private List<SealedBoardCheck> readForBoard(long workspaceId, long boardId, long itemId, UUID reviewId) {
        var rows = checks.findOfBoardReview(workspaceId, itemId, reviewId).stream()
                .filter(ReviewCheck::isAdmissibleProof)
                .toList();
        if (rows.isEmpty() || erased(workspaceId, rows)) return List.of();
        var origins = rows.stream().map(ReviewCheck::getReviewId).collect(Collectors.toSet());
        var reviewsOfChecks = reviews.findByWorkspaceIdAndIdIn(workspaceId, origins);
        if (reviewsOfChecks.size() != origins.size()
                || reviewsOfChecks.stream().anyMatch(row -> row.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION)
                || !availability.unavailable(workspaceId, reviewsOfChecks).isEmpty()) return List.of();
        Map<UUID, SubmittedVersions.Ref> refs = new HashMap<>();
        for (var check : rows) {
            var ref = SubmittedVersions.Ref.of(boardId, check.getRevision());
            // All checks of one review read one version, so a check that names no version voids the whole review.
            if (ref == null) return List.of();
            refs.put(check.getId(), ref);
        }
        var states = versions.states(workspaceId, refs.values());
        if (refs.values().stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE))
            return List.of();
        if (!sourceSuppressions
                .suppressed(workspaceId, ItemKind.CAPTURED_BOARD, Set.of(boardId))
                .isEmpty()) return List.of();
        Map<UUID, AdmittedCheckSnapshot> snapshots;
        try {
            snapshots = proof.snapshots(workspaceId, rows);
        } catch (IllegalArgumentException ended) {
            // The text of a quote ended, so this proof is no longer whole: the review reads as none, as with an
            // erased check.
            return List.of();
        }
        var keys = keys(workspaceId, snapshots.values());
        var names = practiceNames(workspaceId, snapshots.values());
        return rows.stream()
                .map(check -> {
                    var snapshot = Objects.requireNonNull(snapshots.get(check.getId()));
                    return new SealedBoardCheck(
                            snapshot,
                            names.get(snapshot.candidate().practiceVersionId()),
                            Objects.requireNonNull(refs.get(check.getId())).versionId(),
                            check.getRecordedAt(),
                            snapshot.problems().stream()
                                    .collect(Collectors.toMap(
                                            AdmittedProblemSnapshot::id,
                                            problem -> Objects.requireNonNull(keys.get(problem.id())))));
                })
                .toList();
    }

    /** The key of each problem that one of the checks saw, by the problem's id. */
    private Map<UUID, String> keys(long workspaceId, Collection<AdmittedCheckSnapshot> snapshots) {
        var ids = snapshots.stream()
                .flatMap(snapshot -> snapshot.problems().stream())
                .map(AdmittedProblemSnapshot::id)
                .collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return problems.findByWorkspaceIdAndIdIn(workspaceId, ids).stream()
                .collect(Collectors.toMap(Problem::getId, Problem::getKey));
    }

    /** The name of each practice version that made one of the checks, by the version's id. */
    private Map<Long, String> practiceNames(long workspaceId, Collection<AdmittedCheckSnapshot> snapshots) {
        var ids = snapshots.stream()
                .map(snapshot -> snapshot.candidate().practiceVersionId())
                .collect(Collectors.toSet());
        return practices.versions(workspaceId, ids).values().stream()
                .collect(Collectors.toMap(
                        VersionFacts::id,
                        version -> Objects.requireNonNullElse(version.title(), version.practiceSlug())));
    }

    /**
     * Whether an erasure froze or already deleted one of the rows, which voids the review as an ended version does. An
     * active erasure deletes a frozen check in a later step than the rows that name its people (#5223). One that
     * completed after the rows were read has cleared its selection (#5649), so the rows are looked up again after it.
     */
    private boolean erased(long workspaceId, List<ReviewCheck> rows) {
        var ids = rows.stream().map(ReviewCheck::getId).toList();
        return !removals.held(Removals.Held.CHECK, ids).isEmpty()
                || checks.findStoredIds(workspaceId, ids).size() != ids.size();
    }
}
