package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdingsTest;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ResearchReviewsAdapterTest extends BaseUnitTest {
    private static final ResearchWindow WINDOW = new ResearchWindow(
            7L, List.of(1L), Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));

    private final ResearchRowsRepository rows = mock(ResearchRowsRepository.class);

    /** The person whom a reason is about can be one who gave no research consent. */
    @Test
    void shouldExportAReasonOnlyWhenStaffReadItOnAPersonalReview() {
        assertThat(exported(
                        "CONSENT_WITHHELD",
                        "CHECKS_PENDING",
                        "RESULT_WITHHELD",
                        "EVIDENCE_TOO_LARGE",
                        "COPY_AUTHORITY_UNAVAILABLE",
                        "PERSON_DATA_ERASED",
                        CandidateRefusal.MALFORMED_CANDIDATE.wireValue(),
                        "NO_RECORDED_RESULT",
                        null))
                .containsExactly(
                        "ROLE_UNAVAILABLE",
                        "CHECKS_PENDING",
                        "RESULT_WITHHELD",
                        "UNLISTED_CODE",
                        "UNLISTED_CODE",
                        "UNLISTED_CODE",
                        "UNLISTED_CODE",
                        "UNLISTED_CODE",
                        null);
    }

    /** {@link ReviewWithholdingsTest} decides each reason for staff, so a new reason needs one decision for both. */
    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdingsTest#everyReason")
    void shouldLeaveOutOfTheFileEachReasonThatStaffDoNotRead(String reason) {
        var staffRead = ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, reason);
        // A consent that is not in place reads as an unavailable role in every place.
        boolean listed = reason.equals(staffRead) || reason.equals(ReviewWithholdings.CONSENT_WITHHELD);

        assertThat(exported(reason)).containsExactly(listed ? staffRead : "UNLISTED_CODE");
    }

    private List<@Nullable String> exported(@Nullable String... stored) {
        var practices =
                Arrays.stream(stored).map(ResearchReviewsAdapterTest::ran).toList();
        when(rows.reviewPractices(eq(7L), any())).thenReturn(practices);
        return new ResearchReviewsAdapter(rows)
                .read(WINDOW, ResearchRows.NONE).reviewPractices().stream()
                        .<@Nullable String>map(ReviewPracticeRow::reason)
                        .toList();
    }

    private static ResearchRowsRepository.ReviewPracticeRow ran(@Nullable String reason) {
        var row = mock(ResearchRowsRepository.ReviewPracticeRow.class);
        when(row.getReason()).thenReturn(reason);
        return row;
    }
}
