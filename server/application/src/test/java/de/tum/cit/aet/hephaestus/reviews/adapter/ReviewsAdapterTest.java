package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ReviewsAdapterTest extends BaseUnitTest {
    private final ResearchRowsRepository rows = mock(ResearchRowsRepository.class);

    /** The person whose setting held a practice back can be one who gave no research consent. */
    @Test
    void shouldNotTellThatAPersonHeldAPracticeBack() {
        var practices = List.of(ran("CONSENT_WITHHELD"), ran("NO_RECORDED_RESULT"), ran("UNLISTED_CODE"), ran(null));
        when(rows.reviewPractices(eq(7L), any())).thenReturn(practices);

        var read = new ReviewsAdapter(mock(UsageReleaseRepository.class), rows).forResearch(7L, Set.of());

        assertThat(read.practices())
                .extracting(ReviewPracticeRow::reason)
                .containsExactly("WORK_NOT_PERMITTED", "NO_RECORDED_RESULT", "UNLISTED_CODE", null);
    }

    private static ResearchRowsRepository.ReviewPracticeRow ran(@Nullable String reason) {
        var row = mock(ResearchRowsRepository.ReviewPracticeRow.class);
        when(row.getReason()).thenReturn(reason);
        return row;
    }
}
