package de.tum.cit.aet.hephaestus.reviews.runs.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.contract.ResearchChecks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ResearchChecksAdapterTest extends BaseUnitTest {
    private static final int LIMIT = 5;

    private final ResearchRowsRepository rows = mock(ResearchRowsRepository.class);

    @Test
    void shouldReadAWindowThatHoldsExactlyTheLimit() {
        assertThat(readWith(LIMIT)).isPresent();

        verify(rows).checks(eq(7L), any(), any(), any());
    }

    @Test
    void shouldAnswerNothingOverTheLimitBeforeItReadsTheResults() {
        assertThat(readWith(LIMIT + 1L)).isEmpty();

        verify(rows, never()).checks(anyLong(), any(), any(), any());
        verify(rows, never()).problems(anyLong(), any(), any(), any());
    }

    private Optional<ResearchChecks.Found> readWith(long results) {
        when(rows.countChecks(eq(7L), any(), any(), any())).thenReturn(results);
        return new ResearchChecksAdapter(rows)
                .read(
                        7L,
                        Set.of(1L),
                        Instant.parse("2026-01-01T00:00:00Z"),
                        Instant.parse("2026-02-01T00:00:00Z"),
                        LIMIT);
    }
}
