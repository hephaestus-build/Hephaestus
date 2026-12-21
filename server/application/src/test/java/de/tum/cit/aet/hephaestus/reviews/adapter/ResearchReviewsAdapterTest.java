package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ResearchReviewsAdapterTest extends BaseUnitTest {
    private static final ResearchWindow WINDOW = new ResearchWindow(
            7L, List.of(1L), Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));

    private final ResearchRowsRepository rows = mock(ResearchRowsRepository.class);

    /** The person whose setting held a practice back can be one who gave no research consent. */
    @Test
    void shouldNotTellThatAPersonHeldAPracticeBack() {
        var practices = List.of(ran("CONSENT_WITHHELD"), ran("NO_RECORDED_RESULT"), ran("UNLISTED_CODE"), ran(null));
        when(rows.reviewPractices(eq(7L), any())).thenReturn(practices);
        var read = new ResearchRows();

        new ResearchReviewsAdapter(rows).read(WINDOW, read);

        assertThat(read.reviewPractices())
                .extracting(ReviewPracticeRow::reason)
                .containsExactly("ROLE_UNAVAILABLE", "NO_RECORDED_RESULT", "UNLISTED_CODE", null);
    }

    private static ResearchRowsRepository.ReviewPracticeRow ran(@Nullable String reason) {
        var row = mock(ResearchRowsRepository.ReviewPracticeRow.class);
        when(row.getReason()).thenReturn(reason);
        return row;
    }
}
