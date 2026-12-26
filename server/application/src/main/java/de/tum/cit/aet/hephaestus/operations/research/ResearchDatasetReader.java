package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ItemRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads one workspace's research rows for the authorised participants from a single snapshot. Practices answers
 * through {@link ResearchPractices}. Reviews and the Mentor implement the {@link ResearchDatasetSource}s. Every part
 * binds the workspace in every statement, joins stay on the workspace-composite keys, and the number of statements does
 * not depend on the number of participants or reviews. A part that pages through candidates, such as the feedback part,
 * runs two statements per page: one for the keys, one for the audience rule.
 *
 * <p>Results are not filtered by {@code evidence_version}: migrated version-0 history is part of the
 * dataset and keeps its own honest markers.
 */
@Component
@ConditionalOnServerRole
class ResearchDatasetReader {

    private final ResearchDatasetRepository rows;
    private final ResearchParticipationQuery consent;
    private final List<ResearchDatasetSource> sources;
    private final ResearchPractices practices;
    private final WorkItems workItems;

    ResearchDatasetReader(
            ResearchDatasetRepository rows,
            ResearchParticipationQuery consent,
            List<ResearchDatasetSource> sources,
            ResearchPractices practices,
            WorkItems workItems) {
        this.rows = rows;
        this.consent = consent;
        this.sources = sources.stream()
                .sorted(Comparator.comparing(ResearchDatasetSource::phase))
                .toList();
        this.practices = practices;
        this.workItems = workItems;
    }

    /**
     * The grants and the rows they authorise come from the same snapshot. The window is half-open, {@code [from, to)}.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 300)
    public ResearchSnapshot read(long workspaceId, Instant from, Instant to) {
        var question = consent.currentQuestion()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "This instance does not run a research program."));
        Instant cutoff = rows.cutoff();
        if (to.isAfter(cutoff.plusSeconds(86_400))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The window cannot end after today.");
        }
        Map<Long, Long> grants = consent.currentGrants(rows.members(workspaceId));
        var window = new ResearchWindow(workspaceId, List.copyOf(grants.keySet()), from, to);
        var read = ResearchRows.NONE;
        for (var source : sources) read = source.read(window, read);
        read = withPractices(workspaceId, read);
        var itemIds = Stream.concat(
                        read.results().stream().map(ResultRow::itemId),
                        read.feedback().stream().map(FeedbackRow::itemId).filter(Objects::nonNull))
                .collect(Collectors.toSet());
        var kinds = workItems.kinds(workspaceId, itemIds);
        if (!kinds.keySet().equals(itemIds)) {
            throw new IllegalStateException("The research dataset could not resolve its items.");
        }
        read = read.withItems(kinds.entrySet().stream()
                .map(item -> new ItemRow(item.getKey(), item.getValue()))
                .toList());
        return new ResearchSnapshot(workspaceId, cutoff, question, grants, read);
    }

    /** Adds the practices and versions that the results and the reviews name, and what this release ships. */
    private ResearchRows withPractices(long workspaceId, ResearchRows read) {
        var practiceIds = Stream.concat(
                        read.results().stream().map(ResultRow::practiceId),
                        read.reviewPractices().stream().map(ReviewPracticeRow::practiceId))
                .collect(Collectors.toSet());
        var versionIds = Stream.concat(
                        read.results().stream().map(ResultRow::practiceVersionId),
                        read.reviewPractices().stream().map(ReviewPracticeRow::practiceVersionId))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return read.withPractices(practices.practices(workspaceId, practiceIds))
                .withPracticeVersions(practices.versions(workspaceId, versionIds))
                .withBundled(practices.shipped());
    }
}
