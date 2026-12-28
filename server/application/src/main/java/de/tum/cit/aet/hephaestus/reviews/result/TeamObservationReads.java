package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.TeamObservation;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads observations from team reviews by reference for Ask privately.
 * The version must be available, and the item and team must stand.
 * The content audience guard must admit the reader, and no active erasure may have frozen the observation.
 * The caller checks source attribution before this load and again before rendering the observations.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TeamObservationReads {
    private final ResultRepository results;
    private final ItemIndexService items;
    private final ProblemRepository problems;
    private final ReviewPracticeQueries practices;
    private final SubmittedVersions versions;
    private final ContentAudienceGuard audience;
    private final Removals removals;
    private final ReviewLiveQueryService live;
    private final TeamItemAttribution attribution;
    private final NotReadLines notReadLines;

    @Transactional(readOnly = true)
    public Map<UUID, TeamObservation> read(
            long workspaceId, long accountId, UUID teamId, SubmittedVersions.Ref version, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()
                || !attribution
                        .check(workspaceId, List.of(version.teamItemId()))
                        .allows(workspaceId, version.teamItemId())) return Map.of();
        if (versions.states(workspaceId, List.of(version)).get(version) != SubmittedVersions.State.AVAILABLE)
            return Map.of();
        var readable = new HashSet<>(audience.readableObservations(workspaceId, resultIds, accountId));
        // An active erasure deletes a frozen result in a later step than the rows that name its people (#5223).
        readable.removeAll(removals.held(Removals.Held.RESULT, readable));
        if (readable.isEmpty()) return Map.of();
        var candidates =
                results
                        .findOfTeamVersion(
                                workspaceId, teamId, version.versionId().toString(), readable)
                        .stream()
                        .filter(Result::isAdmissibleProof)
                        .toList();
        if (candidates.isEmpty()) return Map.of();
        // The item index owns which team item a reviewed item stands for.
        var reviewed = items.findAll(
                workspaceId,
                candidates.stream().map(Result::getItemId).distinct().toList());
        var enabled = live.enabledResultIds(workspaceId, candidates);
        var rows = candidates.stream()
                .filter(row -> enabled.contains(row.getId()))
                .filter(row -> {
                    var item = reviewed.get(row.getItemId());
                    return item != null
                            && item.kind().isTeamWork()
                            && Long.valueOf(version.teamItemId()).equals(item.sourceId());
                })
                .toList();
        if (rows.isEmpty()) return Map.of();
        var definitions = practices.versions(
                workspaceId,
                rows.stream()
                        .map(Result::getPracticeVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        Map<UUID, List<Problem>> found = problems
                .findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspaceId, rows.stream().map(Result::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(Problem::getResultId));
        var notRead = notReadLines.of(workspaceId, rows);
        Map<UUID, TeamObservation> observations = new LinkedHashMap<>();
        for (Result row : rows) {
            // An admissible proof names its practice version.
            var definition = PracticeVersionFacts.pinned(definitions, row.getPracticeId(), row.getPracticeVersionId());
            if (definition == null) continue;
            observations.put(
                    row.getId(),
                    new TeamObservation(
                            row.getId(),
                            definition.practiceSlug(),
                            definition.name(),
                            row.getOutcome(),
                            row.getSummary(),
                            row.getExplanation(),
                            notRead.get(row.getId()),
                            row.getRecordedAt(),
                            found.getOrDefault(row.getId(), List.of()).stream()
                                    .map(problem -> new AssessmentPort.Problem(
                                            problem.getId(), problem.getSeverity(), problem.getSummary(), null, null))
                                    .toList()));
        }
        return observations;
    }
}
