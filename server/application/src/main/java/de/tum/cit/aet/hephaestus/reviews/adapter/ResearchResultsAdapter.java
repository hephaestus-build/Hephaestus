package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ProblemRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The results and problems of the research export, without those of a team review. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchResultsAdapter implements ResearchDatasetSource {
    private final ResearchRowsRepository rows;

    @Override
    public Phase phase() {
        return Phase.RESULTS;
    }

    @Override
    public ResearchRows read(ResearchWindow window, ResearchRows earlier) {
        long workspaceId = window.workspaceId();
        Long[] accounts = window.accountIds();
        window.requireWithin(
                ResearchWindow.Limit.RESULTS, rows.countResults(workspaceId, accounts, window.from(), window.to()));
        return earlier.withResults(rows.results(workspaceId, accounts, window.from(), window.to()).stream()
                        .map(row -> new ResultRow(
                                row.getId(),
                                row.getReviewId(),
                                row.getPracticeId(),
                                row.getPracticeVersionId(),
                                row.getItemId(),
                                row.getDeveloperId(),
                                row.getOutcome(),
                                row.getSeverity(),
                                row.getEvidenceVersion(),
                                row.getEvidenceVersion() == EvidenceVersion.MIGRATED,
                                row.getItemVersionRecorded(),
                                row.getCoverageRecorded(),
                                row.getRecordedAt(),
                                row.getEndedAt(),
                                row.getEndReason(),
                                row.getActiveMark()))
                        .toList())
                .withProblems(rows.problems(workspaceId, accounts, window.from(), window.to()).stream()
                        .map(row ->
                                new ProblemRow(row.getId(), row.getResultId(), row.getPosition(), row.getSeverity()))
                        .toList());
    }
}
