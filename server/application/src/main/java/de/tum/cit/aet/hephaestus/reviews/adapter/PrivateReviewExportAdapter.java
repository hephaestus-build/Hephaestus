package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.adapter.PrivateReviewExportRepository.ObservationRow;
import de.tum.cit.aet.hephaestus.reviews.adapter.PrivateReviewExportRepository.ProblemRow;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The results of an ended version are deleted, so the export never holds an observation of work that is gone. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PrivateReviewExportAdapter implements AccountPrivateReviewExport {
    private final PrivateReviewExportRepository reviews;
    private final WorkspaceSummaryQuery workspaces;
    private final ReviewPracticeQueries practices;

    @Override
    public List<Observation> observations(long accountId) {
        var rows = reviews.findObservations(accountId);
        var named = workspaces.findAllByIds(
                rows.stream().map(ObservationRow::workspaceId).collect(Collectors.toSet()));
        var names = practiceNames(rows);
        var problems = reviews.findProblems(accountId).stream()
                .collect(Collectors.groupingBy(
                        ProblemRow::resultId, Collectors.mapping(ProblemRow::summary, Collectors.toList())));
        return rows.stream()
                .map(row -> new Observation(
                        // A result goes with its workspace, so every one that was read has its workspace.
                        Objects.requireNonNull(named.get(row.workspaceId())).slug(),
                        row.reviewId(),
                        row.versionId(),
                        names.getOrDefault(row.practiceVersionId(), "Practice"),
                        row.outcome(),
                        row.summary(),
                        row.explanation(),
                        problems.getOrDefault(row.resultId(), List.of()),
                        row.recordedAt()))
                .toList();
    }

    /** The name that each practice version had, by its id. A version without a name is absent. */
    private Map<Long, String> practiceNames(List<ObservationRow> rows) {
        var versions = new HashMap<Long, Set<Long>>();
        for (var row : rows) {
            Long version = row.practiceVersionId();
            if (version != null)
                versions.computeIfAbsent(row.workspaceId(), workspace -> new HashSet<>())
                        .add(version);
        }
        var names = new HashMap<Long, String>();
        for (var workspace : versions.entrySet())
            for (var version :
                    practices.versions(workspace.getKey(), workspace.getValue()).values()) {
                String name = version.name();
                if (name != null) names.put(version.id(), name);
            }
        return names;
    }
}
