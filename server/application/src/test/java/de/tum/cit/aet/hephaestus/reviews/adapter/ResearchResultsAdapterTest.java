package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchRows;
import de.tum.cit.aet.hephaestus.operations.research.spi.ResearchWindow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ResearchResultsAdapterTest extends BaseUnitTest {
    private static final ResearchWindow WINDOW = new ResearchWindow(
            7L, List.of(1L), Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-02-01T00:00:00Z"));

    private final ResearchRowsRepository rows = mock(ResearchRowsRepository.class);

    @Test
    void shouldReadAWindowThatHoldsExactlyTheLimit() {
        holds(ResearchWindow.Limit.RESULTS.rows());

        new ResearchResultsAdapter(rows).read(WINDOW, new ResearchRows());

        verify(rows).results(eq(7L), any(), any(), any());
    }

    @Test
    void shouldRefuseAWindowOverTheLimitBeforeItReadsTheResults() {
        holds(ResearchWindow.Limit.RESULTS.rows() + 1L);

        assertThatThrownBy(() -> new ResearchResultsAdapter(rows).read(WINDOW, new ResearchRows()))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));

        verify(rows, never()).results(anyLong(), any(), any(), any());
        verify(rows, never()).problems(anyLong(), any(), any(), any());
    }

    private void holds(long results) {
        when(rows.countResults(eq(7L), any(), any(), any())).thenReturn(results);
    }
}
