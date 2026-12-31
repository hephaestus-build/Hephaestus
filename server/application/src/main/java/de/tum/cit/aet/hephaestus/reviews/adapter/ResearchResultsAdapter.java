package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The results and problems of the research export, without those of a board review. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchResultsAdapter implements ResearchResults {
    private final ResearchRowsRepository rows;

    @Override
    public Optional<Found> read(long workspaceId, Set<Long> accounts, Instant from, Instant to, int limit) {
        Long[] accountIds = accounts.toArray(Long[]::new);
        if (rows.countResults(workspaceId, accountIds, from, to) > limit) return Optional.empty();
        return Optional.of(new Found(
                rows.results(workspaceId, accountIds, from, to).stream()
                        .map(row -> new ResultRow(
                                row.getId(),
                                row.getReviewId(),
                                row.getPracticeId(),
                                row.getPracticeVersionId(),
                                row.getItemId(),
                                row.getAboutAccountId(),
                                row.getOutcome(),
                                row.getSeverity(),
                                row.getEvidenceVersion(),
                                row.getEvidenceVersion() == EvidenceVersion.MIGRATED,
                                row.getRevisionRecorded(),
                                row.getCoverageRecorded(),
                                row.getRecordedAt(),
                                // Nothing stores an end. A newer result is the one end that this read can compute
                                // without the work in its tool.
                                row.getReplacedAt(),
                                row.getReplacedAt() == null ? null : NoLongerHolds.NEWER_RESULT.name(),
                                row.getActiveMark()))
                        .toList(),
                rows.problems(workspaceId, accountIds, from, to).stream()
                        .map(row ->
                                new ProblemRow(row.getId(), row.getResultId(), row.getPosition(), row.getSeverity()))
                        .toList()));
    }
}
