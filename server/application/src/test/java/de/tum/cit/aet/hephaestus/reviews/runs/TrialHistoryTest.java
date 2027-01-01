package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class TrialHistoryTest {
    private static final long WS = 7;
    private static final long ADMIN = 8;

    private final UUID run = UUID.randomUUID();
    private final RunAuthority authority = mock(RunAuthority.class);
    private final ReviewRunRepository runs = mock(ReviewRunRepository.class);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final TrialHistory history = new TrialHistory(
            authority,
            runs,
            transactions,
            mock(ReviewTermination.class),
            mock(ReviewRuntimeQuery.class),
            mock(RunHistory.class),
            mock(PinnedEvidence.class));

    @Test
    void shouldAnswerLikeAnUnknownTrialWhenTheAuthorityRefusesTheRun() {
        when(authority.held(eq(WS), eq(run), any())).thenThrow(new IllegalArgumentException("denied"));

        assertThatThrownBy(() -> history.read(WS, ADMIN, run)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldLeaveATestOutOfTheReportWhenTheAuthorityRefusesItsRun() {
        var cases = List.of(UUID.randomUUID());
        when(transactions.readOfWorkspace(anyLong(), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(runs.newestTests(WS, cases, "review", List.of("2"))).thenReturn(List.of(run));
        when(authority.held(eq(WS), eq(run), any())).thenThrow(new IllegalArgumentException("denied"));

        assertThat(history.newest(WS, ADMIN, cases, "review", List.of("2"))).isEmpty();
    }

    @Test
    void shouldNotCallATrialUnknownWhileTheAuthorityIsBusy() {
        when(authority.held(eq(WS), eq(run), any())).thenThrow(new IllegalStateException("busy"));

        assertThatThrownBy(() -> history.read(WS, ADMIN, run)).isInstanceOf(IllegalStateException.class);
    }
}
