package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedSnapshots;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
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
    private final SubmittedSnapshots storedSnapshots;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final ProblemRepository problems;
    private final PracticeVersions practices;

    @Override
    @Transactional(readOnly = true)
    public List<SealedTeamResult> forTeam(long workspaceId, UUID teamId, UUID reviewId) {
        return readForTeam(workspaceId, teamId, reviewId);
    }

    /** The read of {@link #forTeam}, which {@link #previousForTeam} calls inside its own transaction. */
    private List<SealedTeamResult> readForTeam(long workspaceId, UUID teamId, UUID reviewId) {
        var linked = results.findOfTeamReview(workspaceId, teamId, reviewId).stream()
                .filter(Result::isAdmissibleProof)
                .toList();
        if (linked.isEmpty()) return List.of();
        if (erased(workspaceId, linked)) return List.of();
        var itemRows = items.findAll(
                workspaceId, linked.stream().map(Result::getItemId).distinct().toList());
        Map<UUID, SubmittedVersions.Ref> refs = new HashMap<>();
        Map<String, Set<Long>> sources = new HashMap<>();
        for (var result : linked) {
            var item = itemRows.get(result.getItemId());
            if (item == null || !item.kind().isTeamWork()) return List.of();
            var ref = SubmittedVersions.Ref.of(item.sourceId(), result.getItemVersion());
            // All results of one review read one version, so a result that names no version voids the whole review.
            if (ref == null) return List.of();
            refs.put(result.getId(), ref);
            sources.computeIfAbsent(item.kind().value(), kind -> new HashSet<>())
                    .add(ref.teamItemId());
        }
        var states = versions.states(workspaceId, refs.values());
        if (refs.values().stream().anyMatch(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE))
            return List.of();
        if (sources.entrySet().stream()
                .anyMatch(source -> !sourceSuppressions
                        .suppressed(workspaceId, source.getKey(), source.getValue())
                        .isEmpty())) return List.of();
        var snapshots = proof.snapshots(workspaceId, linked);
        Map<UUID, Map<UUID, String>> identities = new HashMap<>();
        for (var problem : problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                workspaceId, linked.stream().map(Result::getId).toList())) {
            var identity = problem.getIdentity();
            if (identity != null) {
                identities
                        .computeIfAbsent(problem.getResultId(), id -> new HashMap<>())
                        .put(problem.getId(), identity);
            }
        }
        var places = places(workspaceId, refs, snapshots);
        var names = practiceNames(workspaceId, snapshots.values());
        return linked.stream()
                .map(result -> {
                    var snapshot = Objects.requireNonNull(snapshots.get(result.getId()));
                    return new SealedTeamResult(
                            snapshot,
                            names.get(snapshot.candidate().practiceVersionId()),
                            Objects.requireNonNull(refs.get(result.getId())).teamItemId(),
                            Objects.requireNonNull(refs.get(result.getId())).versionId(),
                            result.getRecordedAt(),
                            identities.getOrDefault(result.getId(), Map.of()),
                            places.getOrDefault(result.getId(), List.of()));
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

    /** Where each result and its problems point in the work, as far as the version that the result read stores it. */
    private Map<UUID, List<Place>> places(
            long workspaceId, Map<UUID, SubmittedVersions.Ref> refs, Map<UUID, AdmittedResultSnapshot> snapshots) {
        Map<UUID, List<CitedElement>> cited = new HashMap<>();
        snapshots.forEach((id, snapshot) -> {
            var version = Objects.requireNonNull(refs.get(id)).versionId();
            cited.put(
                    id,
                    Stream.concat(
                                    snapshot.candidate().evidence().citations().stream(),
                                    snapshot.problems().stream()
                                            .flatMap(problem -> problem.candidate().citations().stream()))
                            .map(EvidenceCitation::anchor)
                            .filter(Objects::nonNull)
                            .filter(anchor -> anchor.versionId().equals(version.toString()))
                            .map(anchor -> new CitedElement(
                                    new SubmittedSnapshots.SnapshotRef(version, anchor.snapshotKey()),
                                    anchor.elementId()))
                            .distinct()
                            .toList());
        });
        var wanted = cited.values().stream()
                .flatMap(List::stream)
                .map(CitedElement::snapshot)
                .collect(Collectors.toSet());
        if (wanted.isEmpty()) return Map.of();
        var ids = storedSnapshots.ids(workspaceId, wanted);
        var stored = storedSnapshots
                .labels(
                        workspaceId,
                        cited.values().stream()
                                .flatMap(List::stream)
                                .flatMap(element -> element.in(ids))
                                .collect(Collectors.toSet()))
                .keySet();
        return cited.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        entry -> entry.getValue().stream()
                                .flatMap(element -> element.in(ids))
                                .filter(stored::contains)
                                .map(element -> new Place(element.snapshotId(), element.elementId()))
                                .toList()));
    }

    /** An element as a citation names it: by its snapshot's key, not by the stored snapshot's id. */
    private record CitedElement(SubmittedSnapshots.SnapshotRef snapshot, String elementId) {
        Stream<SubmittedSnapshots.ElementRef> in(Map<SubmittedSnapshots.SnapshotRef, UUID> ids) {
            UUID id = ids.get(snapshot);
            return id == null ? Stream.empty() : Stream.of(new SubmittedSnapshots.ElementRef(id, elementId));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreviousTeamReview> previousForTeam(long workspaceId, UUID teamId, UUID reviewId) {
        return results.findPreviousTeamReview(workspaceId, teamId, reviewId).flatMap(previous -> {
            var rows = readForTeam(workspaceId, teamId, previous.getId());
            return rows.isEmpty()
                    ? Optional.empty()
                    : Optional.of(new PreviousTeamReview(previous.getId(), previous.getSealedAt(), rows));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> teamReviewsOf(long workspaceId, UUID teamId, UUID reviewId) {
        return results.findTeamReviewsOfItem(workspaceId, teamId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> sealedAt(long workspaceId, UUID teamId, UUID reviewId) {
        return results.findTeamReviewSeal(workspaceId, teamId, reviewId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> endedVersions(long workspaceId, long teamItemId, Collection<UUID> versionIds) {
        var refs = versionIds.stream()
                .distinct()
                .map(id -> new SubmittedVersions.Ref(teamItemId, id))
                .toList();
        var states = versions.states(workspaceId, refs);
        return refs.stream()
                .filter(ref -> states.get(ref) != SubmittedVersions.State.AVAILABLE)
                .map(SubmittedVersions.Ref::versionId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
