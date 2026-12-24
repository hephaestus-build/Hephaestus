package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.spi.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeAssignments;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeAssignments.AssignedPractice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository.CoveragePair;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageFileDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFileCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanExcludedFileDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemExclusionReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

/** The limit of the two lists. {@link ReviewFileCoverageIntegrationTest} reads the rows that they list. */
@SuppressWarnings("UnusedVariable") // Mockito passes the mocks to the service, which reads them all.
class ReviewFileCoverageServiceTest extends BaseUnitTest {

    private static final long WORKSPACE = 1L;
    private static final long PRACTICE = 2L;
    private static final long READER = 3L;
    private static final int CAP = 10_000;

    @Mock
    private ReviewRepository reviews;

    @Mock
    private ReviewPracticeRepository assignments;

    @Mock
    private ReviewPracticeAssignments labels;

    @Mock
    private ReviewPracticeQueries practices;

    @Mock
    private ReviewItemRepository members;

    @Mock
    private ReviewContentStates contentStates;

    @Mock
    private ContentAudienceGuard audience;

    @Mock
    private ItemIndexService items;

    @Mock
    private ScanReportService scanReports;

    @Mock
    private TeamReviewQueryService teamReviews;

    @Mock
    private ResultFactsQuery results;

    @InjectMocks
    private ReviewFileCoverageService service;

    @Test
    void shouldListTenThousandFilesOfEachListWhenThereAreNoMore() {
        var read = coverage(CAP);

        assertThat(read.fileCount()).isEqualTo(CAP);
        assertThat(read.truncated()).isFalse();
        assertThat(read.files()).hasSize(CAP);
        assertThat(read.excludedCount()).isEqualTo(CAP);
        assertThat(read.excludedTruncated()).isFalse();
        assertThat(read.excluded()).hasSize(CAP);
    }

    @Test
    void shouldStopEachListAtTenThousandEntriesInPathOrderAndCountTheRest() {
        var read = coverage(CAP + 1);

        assertThat(read.fileCount()).isEqualTo(CAP + 1);
        assertThat(read.truncated()).isTrue();
        assertThat(read.files()).hasSize(CAP);
        assertThat(read.files())
                .extracting(ReviewCoverageFileDTO::path)
                .startsWith("gen/00000")
                .endsWith("gen/09999");
        assertThat(read.excludedCount()).isEqualTo(CAP + 1);
        assertThat(read.excludedTruncated()).isTrue();
        var excluded = Objects.requireNonNull(read.excluded());
        assertThat(excluded).hasSize(CAP);
        assertThat(excluded.getFirst().path()).isEqualTo("ex/00000");
        assertThat(excluded.getLast().path()).isEqualTo("ex/09999");
    }

    /** The coverage of a review with {@code count} listed and as many excluded files, stored in reverse path order. */
    private ReviewFileCoverageDTO coverage(int count) {
        var review = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .status(ReviewStatus.RUNNING)
                .audience(ReviewAudience.OPERATIONAL)
                .build();
        List<CoveragePair> pairs = new ArrayList<>();
        Map<Long, String> paths = new HashMap<>();
        List<ScanExcludedFileDTO> excluded = new ArrayList<>();
        for (int index = count - 1; index >= 0; index--) {
            pairs.add(new ListedPair(index));
            paths.put((long) index, "gen/%05d".formatted(index));
            excluded.add(new ScanExcludedFileDTO(
                    Integer.toString(index), "ex/%05d".formatted(index), ItemExclusionReason.BINARY_FILE, 1));
        }
        when(reviews.findByIdAndWorkspaceId(review.getId(), WORKSPACE)).thenReturn(Optional.of(review));
        when(members.coveragePairs(WORKSPACE, review.getId())).thenReturn(pairs);
        when(items.paths(eq(WORKSPACE), any())).thenReturn(paths);
        when(labels.assignedPractices(eq(WORKSPACE), any()))
                .thenReturn(Map.of(PRACTICE, new AssignedPractice("clear-files", PracticeEditedIn.HEPHAESTUS)));
        when(scanReports.exclusions(review)).thenReturn(excluded);
        return service.coverage(WORKSPACE, review.getId(), READER);
    }

    private record ListedPair(long itemId) implements CoveragePair {
        @Override
        public long getItemId() {
            return itemId;
        }

        @Override
        public long getPracticeId() {
            return PRACTICE;
        }

        @Override
        public String getState() {
            return "LISTED";
        }

        @Override
        public @Nullable String getReason() {
            return null;
        }

        @Override
        public @Nullable UUID getResultId() {
            return null;
        }

        @Override
        public boolean getOnReviewedItem() {
            return false;
        }
    }
}
