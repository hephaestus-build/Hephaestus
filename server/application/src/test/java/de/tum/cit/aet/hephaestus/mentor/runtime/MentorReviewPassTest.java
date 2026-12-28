package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorReviewPassTest {
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final MentorBoardAttempts boardAttempts = mock(MentorBoardAttempts.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorReviewPass pass =
            new MentorReviewPass(new MentorReviewProperties(true), intake, boardAttempts, meters);

    @Test
    void shouldTakeUpABoardsSealedReviewsAndStillEndItsOverdueWorkWhenThatFails() {
        var board = new ReviewScope.Board(3L, 7L);
        when(boardAttempts.boards(null, MentorReviewPass.OWNERS_PER_PAGE)).thenReturn(List.of(board));
        when(intake.admit(board, MentorReviewPass.EVENTS_PER_BOARD)).thenThrow(new IllegalStateException("intake"));

        pass.run();

        verify(intake).admit(board, MentorReviewPass.EVENTS_PER_BOARD);
        verify(boardAttempts).control(board, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_BOARD);
        assertThat(failures("intake")).isEqualTo(1.0);
    }

    @Test
    void shouldRegisterEachStepItCountsAtZeroBeforeAnyFailure() {
        pass.registerFailures();

        for (String step : List.of("intake", "board")) {
            assertThat(meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                            .tag("step", step)
                            .counter())
                    .as(step)
                    .isNotNull();
            assertThat(failures(step)).as(step).isZero();
        }
    }

    private double failures(String step) {
        var counter = meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                .tag("step", step)
                .counter();
        return counter == null ? 0 : counter.count();
    }
}
