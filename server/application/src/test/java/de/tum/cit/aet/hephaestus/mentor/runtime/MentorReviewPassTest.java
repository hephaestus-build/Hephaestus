package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorReviewPassTest {
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final MentorWorkPlaceAttempts placeAttempts = mock(MentorWorkPlaceAttempts.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorReviewPass pass = new MentorReviewPass(
            new MentorReviewProperties(true), intake, attempts, teamAttempts, placeAttempts, meters);

    @Test
    void shouldStillEndAnAccountsOverdueWorkWhenItsIntakeFails() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L));
        when(intake.admit(7L, MentorReviewPass.EVENTS_PER_ACCOUNT)).thenThrow(new IllegalStateException("intake"));

        pass.run();

        verify(attempts).control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
        assertThat(failures("intake")).isEqualTo(1.0);
    }

    @Test
    void shouldStillTakeUpTheNextAccountsReviewsWhenOneAccountsTimeoutsFail() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L, 8L));
        when(attempts.control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT))
                .thenThrow(new IllegalStateException("timeouts"));

        pass.run();

        verify(intake).admit(8L, MentorReviewPass.EVENTS_PER_ACCOUNT);
        verify(attempts).control(8L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
        assertThat(failures("timeouts")).isEqualTo(1.0);
        assertThat(failures("intake")).isZero();
    }

    /** The same pass takes up a team's sealed reviews, and a failed intake still lets the team's overdue work end. */
    @Test
    void shouldTakeUpATeamsSealedReviewsAndStillEndItsOverdueWorkWhenThatFails() {
        var team = new ReviewScope.Team(3L, UUID.randomUUID());
        when(teamAttempts.teams(null, MentorReviewPass.OWNERS_PER_PAGE)).thenReturn(List.of(team));
        when(intake.admit(team, MentorReviewPass.EVENTS_PER_ACCOUNT)).thenThrow(new IllegalStateException("intake"));

        pass.run();

        verify(intake).admit(team, MentorReviewPass.EVENTS_PER_ACCOUNT);
        verify(teamAttempts).control(team, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
        assertThat(failures("intake")).isEqualTo(1.0);
    }

    /** Each review request that the control pass ends counts as not run in the outcome metric. */
    @Test
    void shouldCountTheReviewsThatTheControlPassEndedAsNotRun() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L));
        when(attempts.control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT))
                .thenReturn(2);

        pass.run();

        var counter = Objects.requireNonNull(meters.find(MentorMetrics.REVIEW_OUTCOME)
                .tag("outcome", "NOT_RUN")
                .counter());
        assertThat(counter.count()).isEqualTo(2.0);
    }

    @Test
    void shouldRegisterEachStepItCountsAtZeroBeforeAnyFailure() {
        pass.registerFailures();

        for (String step : List.of("intake", "timeouts", "team")) {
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
