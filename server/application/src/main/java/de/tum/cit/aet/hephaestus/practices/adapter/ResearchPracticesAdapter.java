package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchDatasetSource;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.PracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.PracticeVersionRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ResultRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.BundledStandards;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The practices and practice versions that the results and the reviews of the research export name, and the
 * definitions that this release ships, so the export can say which of them it matches.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchPracticesAdapter implements ResearchDatasetSource {
    private final ResearchPracticeRepository rows;
    private final BundledStandards bundled;

    @Override
    public Phase phase() {
        return Phase.CATALOG;
    }

    @Override
    public ResearchRows read(ResearchWindow window, ResearchRows earlier) {
        Long[] practiceIds = Stream.concat(
                        earlier.results().stream().map(ResultRow::practiceId),
                        earlier.reviewPractices().stream().map(ReviewPracticeRow::practiceId))
                .distinct()
                .toArray(Long[]::new);
        Long[] versionIds = Stream.concat(
                        earlier.results().stream().map(ResultRow::practiceVersionId),
                        earlier.reviewPractices().stream().map(ReviewPracticeRow::practiceVersionId))
                .filter(Objects::nonNull)
                .distinct()
                .toArray(Long[]::new);
        return earlier.withPractices(rows.practices(window.workspaceId(), practiceIds).stream()
                        .map(row -> new PracticeRow(row.getId(), row.getCatalogSlug()))
                        .toList())
                .withPracticeVersions(rows.versions(window.workspaceId(), versionIds).stream()
                        .map(row -> new PracticeVersionRow(row.getId(), row.getPracticeId(), row.getReviewDigest()))
                        .toList())
                .withBundled(bundled.bySlug().entrySet().stream()
                        .collect(Collectors.toMap(
                                entry -> entry.getKey(),
                                entry -> new ResearchRows.Standard(
                                        entry.getValue().reviewDigest(),
                                        entry.getValue().criteria()))));
    }
}
