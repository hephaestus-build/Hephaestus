package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.adapter.PrivateReviewExportRepository.ObservationRow;
import de.tum.cit.aet.hephaestus.reviews.adapter.PrivateReviewExportRepository.ProblemRow;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewContentStates;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The export holds no observation of a version that ended, also before the job that deletes such results ran. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PrivateReviewExportAdapter {
    private final PrivateReviewExportRepository reviews;
    private final ReviewRepository reviewed;
    private final ReviewContentStates contentStates;
    private final WorkspaceSummaryQuery workspaces;
    private final ReviewPracticeQueries practices;

    public List<Observation> observations(long accountId) {
        var rows = available(reviews.findObservations(accountId));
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

    /**
     * The rows of the versions that are still available, asked after the rows were read. Each problem of the export
     * joins one of these rows, so the problems of an ended version stay out too.
     */
    private List<ObservationRow> available(List<ObservationRow> rows) {
        var ended = new HashSet<UUID>();
        rows.stream()
                .collect(Collectors.groupingBy(
                        ObservationRow::workspaceId, Collectors.mapping(ObservationRow::reviewId, Collectors.toSet())))
                .forEach((workspaceId, ids) -> ended.addAll(
                        contentStates.unavailable(workspaceId, reviewed.findByWorkspaceIdAndIdIn(workspaceId, ids))));
        return rows.stream().filter(row -> !ended.contains(row.reviewId())).toList();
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

    /**
     * One observation, oldest first. It is about the captured work, and names no person.
     *
     * @param versionId the captured version that the review read, as the export's captured work names it
     * @param problems what each problem of the observation says
     */
    public record Observation(
            String workspace,
            UUID reviewId,
            @Nullable String versionId,
            String practice,
            String outcome,
            @Nullable String summary,
            @Nullable String explanation,
            List<String> problems,
            Instant recordedAt) {
        public Observation {
            problems = List.copyOf(problems);
        }
    }
}
