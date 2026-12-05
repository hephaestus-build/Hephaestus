package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

@Tag("unit")
class MentorReviewPassTest {
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final MentorReviewRunner runner = mock(MentorReviewRunner.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final MentorReviewPass pass = new MentorReviewPass(
            new MentorReviewProperties(true),
            intake,
            attempts,
            teamAttempts,
            new StaticListableBeanFactory(Map.of("runner", runner)).getBeanProvider(MentorReviewRunner.class),
            meters);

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
        verify(runner).run(7L);
        assertThat(failures("timeouts")).isEqualTo(1.0);
    }

    /** A failed review attempt is counted by its step, and the next account's attempt still runs. */
    @Test
    void shouldCountAFailedReviewAttemptAndStillRunTheNextAccounts() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L, 8L));
        when(runner.run(7L)).thenThrow(new IllegalStateException("run"));

        pass.run();

        verify(runner).run(8L);
        assertThat(failures("run")).isEqualTo(1.0);
        assertThat(failures("intake")).isZero();
    }

    /** A server without the agent runtime calls no model: intake and the control pass still run. */
    @Test
    void shouldRunNoReviewAttemptWithoutTheAgentRuntime() {
        var withoutRuntime = new MentorReviewPass(
                new MentorReviewProperties(true),
                intake,
                attempts,
                teamAttempts,
                new StaticListableBeanFactory(Map.of()).getBeanProvider(MentorReviewRunner.class),
                meters);
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L));

        withoutRuntime.run();

        verify(attempts).control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
        assertThat(failures("run")).isZero();
    }

    private double failures(String step) {
        var counter = meters.find(MentorMetrics.REVIEW_PASS_FAILURES)
                .tag("step", step)
                .counter();
        return counter == null ? 0 : counter.count();
    }
}
