package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.BoardReviewExportRepository.CheckRow;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.BoardReviewExportRepository.ProblemRow;
import de.tum.cit.aet.hephaestus.reviews.runs.BoardReviewAvailability;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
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

/** The export holds no check of a version that ended, also before the job that deletes such results ran. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class BoardReviewExportAdapter {
    private final BoardReviewExportRepository reviews;
    private final ReviewRepository reviewed;
    private final BoardReviewAvailability availability;
    private final Workspaces workspaces;
    private final ReviewPracticeQueries practices;

    public List<Check> checks(long accountId) {
        var rows = available(reviews.findChecks(accountId));
        var named = workspaces.findAll(rows.stream().map(CheckRow::workspaceId).collect(Collectors.toSet()));
        var names = practiceNames(rows);
        var problems = reviews.findProblems(accountId).stream()
                .collect(Collectors.groupingBy(
                        ProblemRow::checkId, Collectors.mapping(ProblemRow::statement, Collectors.toList())));
        return rows.stream()
                .map(row -> new Check(
                        // A result goes with its workspace, so every one that was read has its workspace.
                        Objects.requireNonNull(named.get(row.workspaceId())).slug(),
                        row.reviewId(),
                        row.versionId(),
                        names.getOrDefault(row.practiceVersionId(), "Practice"),
                        row.outcome(),
                        row.summary(),
                        row.explanation(),
                        problems.getOrDefault(row.checkId(), List.of()),
                        row.recordedAt()))
                .toList();
    }

    /**
     * The rows of the versions that are still available, asked after the rows were read. Each problem of the export
     * joins one of these rows, so the problems of an ended version stay out too.
     */
    private List<CheckRow> available(List<CheckRow> rows) {
        var ended = new HashSet<UUID>();
        rows.stream()
                .collect(Collectors.groupingBy(
                        CheckRow::workspaceId, Collectors.mapping(CheckRow::reviewId, Collectors.toSet())))
                .forEach((workspaceId, ids) -> ended.addAll(
                        availability.unavailable(workspaceId, reviewed.findByWorkspaceIdAndIdIn(workspaceId, ids))));
        return rows.stream().filter(row -> !ended.contains(row.reviewId())).toList();
    }

    /** The name that each practice version had, by its id. A version without a name is absent. */
    private Map<Long, String> practiceNames(List<CheckRow> rows) {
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
     * One check, oldest first. It is about the captured work, and names no person.
     *
     * @param versionId the captured version that the review read, as the export's captured work names it
     * @param problems what each problem of the check says
     */
    public record Check(
            String workspace,
            UUID reviewId,
            @Nullable String versionId,
            String practice,
            String outcome,
            @Nullable String summary,
            @Nullable String explanation,
            List<String> problems,
            Instant recordedAt) {
        public Check {
            problems = List.copyOf(problems);
        }
    }
}
