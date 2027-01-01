package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import static java.util.stream.Collectors.toMap;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.sync.status.ScmResourceCounts;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status.RepositoryCountsRepository.CountsRow;
import java.util.Collection;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** How much of each repository is stored, for all repositories of a connection in one query. */
@Component
@RequiredArgsConstructor
class RepositoryCounts {
    private final RepositoryCountsRepository rows;

    /** The caller names repositories that the workspace connects. A repository with nothing stored counts zero. */
    Map<Long, ScmResourceCounts> of(Collection<Long> repositoryIds) {
        if (repositoryIds.isEmpty()) return Map.of();
        return rows.count(repositoryIds.stream().distinct().toArray(Long[]::new)).stream()
                .collect(toMap(
                        CountsRow::getId,
                        row -> new ScmResourceCounts(
                                row.getIssues(),
                                row.getRequests(),
                                row.getComments(),
                                row.getReviews(),
                                row.getDiffComments(),
                                row.getCommits())));
    }
}
