package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.time.Instant;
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
    private final ResultRepository results;
    private final ResultProofMapper proof;
    private final ItemIndexService items;
    private final SubmittedVersions versions;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final ProblemRepository problems;
    private final PracticeVersions practices;
    private final ReviewRepository reviews;
    private final BoardReviewAvailability availability;

    @Override
    @Transactional(readOnly = true)
    public List<SealedBoardResult> forBoard(long workspaceId, long boardId, UUID reviewId) {
        var item = item(workspaceId, boardId);
        return item == null ? List.of() : readForBoard(workspaceId, boardId, item, reviewId);
    }

    private @Nullable Long item(long workspaceId, long boardId) {
        return items.findSource(workspaceId, ItemKind.CAPTURED_BOARD, boardId)
                .map(ItemRef::itemId)
                .orElse(null);
    }

    /** The read of {@link #forBoard}, which {@link #previousForBoard} calls inside its own transaction. */
    private List<SealedBoardResult> readForBoard(long workspaceId, long boardId, long itemId, UUID reviewId) {
        var rows = results.findOfBoardReview(workspaceId, itemId, reviewId).stream()
                .filter(Result::isAdmissibleProof)
                .toList();
        if (rows.isEmpty() || erased(workspaceId, rows)) return List.of();
        var origins = rows.stream().map(Result::getReviewId).collect(Collectors.toSet());
        var reviewsOfResults = reviews.findByWorkspaceIdAndIdIn(workspaceId, origins);
        if (reviewsOfResults.size() != origins.size()
                || reviewsOfResults.stream()
                        .anyMatch(row -> row.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION)
                || !availability.unavailable(workspaceId, reviewsOfResults).isEmpty()) return List.of();
        Map<UUID, SubmittedVersions.Ref> refs = new HashMap<>();
        for (var result : rows) {
            var ref = SubmittedVersions.Ref.of(boardId, result.getItemVersion());
            // All results of one review read one version, so a result that names no version voids the whole review.
            if (ref == null) return List.of();
            refs.put(result.getId(), ref);
        }
        var states = versions.states(workspaceId, refs.values());
        if (refs.values().stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE))
            return List.of();
        if (!sourceSuppressions
                .suppressed(workspaceId, ItemKind.CAPTURED_BOARD, Set.of(boardId))
                .isEmpty()) return List.of();
        var snapshots = proof.snapshots(workspaceId, rows);
        Map<UUID, Map<UUID, String>> identities = new HashMap<>();
        for (var problem : problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                workspaceId, rows.stream().map(Result::getId).toList())) {
            var identity = problem.getIdentity();
            if (identity != null) {
                identities
                        .computeIfAbsent(problem.getResultId(), id -> new HashMap<>())
                        .put(problem.getId(), identity);
            }
        }
        var names = practiceNames(workspaceId, snapshots.values());
        return rows.stream()
                .map(result -> {
                    var snapshot = Objects.requireNonNull(snapshots.get(result.getId()));
                    return new SealedBoardResult(
                            snapshot,
                            names.get(snapshot.candidate().practiceVersionId()),
                            Objects.requireNonNull(refs.get(result.getId())).versionId(),
                            result.getRecordedAt(),
                            identities.getOrDefault(result.getId(), Map.of()));
                })
                .toList();
    }

    /** The name of each practice version that made one of the results, by the version's id. */
    private Map<Long, String> practiceNames(long workspaceId, Collection<AdmittedResultSnapshot> snapshots) {
        var ids = snapshots.stream()
                .map(snapshot -> snapshot.candidate().practiceVersionId())
                .collect(Collectors.toSet());
        return practices.versions(workspaceId, ids).values().stream()
                .collect(Collectors.toMap(
                        VersionFacts::id,
                        version -> Objects.requireNonNullElse(version.title(), version.practiceSlug())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdmittedResultSnapshot> forOwner(long workspaceId, UUID reviewId, long accountId) {
        var owned = results.findOfOwnerReview(workspaceId, reviewId, accountId).stream()
                .filter(Result::isAdmissibleProof)
                .toList();
        if (owned.isEmpty()) return List.of();
        if (erased(workspaceId, owned)) return List.of();
        var itemRows = items.findAllIndexed(
                workspaceId, owned.stream().map(Result::getItemId).distinct().toList());
        if (owned.stream().anyMatch(result -> {
            var item = itemRows.get(result.getItemId());
            return item == null || item.removed();
        })) return List.of();
        return snapshots(workspaceId, owned);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean onlyAbout(long workspaceId, UUID reviewId, long accountId) {
        return results.findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(workspaceId, reviewId).stream()
                .filter(Result::isAdmissibleProof)
                .allMatch(result -> Objects.equals(result.getDeveloperId(), accountId));
    }

    /**
     * Whether an erasure froze or already deleted one of the rows, which voids the review as an ended version does. An
     * active erasure deletes a frozen result in a later step than the rows that name its people (#5223). One that
     * completed after the rows were read has cleared its selection (#5649), so the rows are looked up again after it.
     */
    private boolean erased(long workspaceId, List<Result> rows) {
        var ids = rows.stream().map(Result::getId).toList();
        return !removals.held(Removals.Held.RESULT, ids).isEmpty()
                || results.findStoredIds(workspaceId, ids).size() != ids.size();
    }

    private List<AdmittedResultSnapshot> snapshots(long workspaceId, List<Result> rows) {
        var snapshots = proof.snapshots(workspaceId, rows);
        return rows.stream()
                .map(result -> Objects.requireNonNull(snapshots.get(result.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreviousBoardReview> previousForBoard(long workspaceId, long boardId, UUID reviewId) {
        var item = item(workspaceId, boardId);
        if (item == null) return Optional.empty();
        return results.findPreviousBoardReview(workspaceId, item, reviewId).flatMap(previous -> {
            var rows = readForBoard(workspaceId, boardId, item, previous.getId());
            return rows.isEmpty()
                    ? Optional.empty()
                    : Optional.of(new PreviousBoardReview(previous.getId(), previous.getSealedAt(), rows));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> sealedAt(long workspaceId, long boardId, UUID reviewId) {
        return Optional.ofNullable(item(workspaceId, boardId))
                .flatMap(item -> results.findBoardReviewSeal(workspaceId, item, reviewId));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> endedVersions(long workspaceId, long boardId, Collection<UUID> versionIds) {
        var refs = versionIds.stream()
                .distinct()
                .map(id -> new SubmittedVersions.Ref(boardId, id))
                .toList();
        var states = versions.states(workspaceId, refs);
        return refs.stream()
                .filter(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE)
                .map(SubmittedVersions.Ref::versionId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
