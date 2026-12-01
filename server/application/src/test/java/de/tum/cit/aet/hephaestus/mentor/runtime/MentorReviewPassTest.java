package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MentorReviewPassTest {
    private final MentorReviewIntakePass intake = mock(MentorReviewIntakePass.class);
    private final MentorAttempts attempts = mock(MentorAttempts.class);
    private final MentorTeamAttempts teamAttempts = mock(MentorTeamAttempts.class);
    private final MentorReviewPass pass =
            new MentorReviewPass(new MentorReviewProperties(true), intake, attempts, teamAttempts);

    @Test
    void shouldStillEndAnAccountsOverdueWorkWhenItsIntakeFails() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L));
        when(intake.admit(7L, MentorReviewPass.EVENTS_PER_ACCOUNT)).thenThrow(new IllegalStateException("intake"));

        pass.run();

        verify(attempts).control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
    }

    @Test
    void shouldStillTakeUpTheNextAccountsReviewsWhenOneAccountsTimeoutsFail() {
        when(intake.owners(anyLong(), anyInt())).thenReturn(List.of(7L, 8L));
        when(attempts.control(7L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT))
                .thenThrow(new IllegalStateException("timeouts"));

        pass.run();

        verify(intake).admit(8L, MentorReviewPass.EVENTS_PER_ACCOUNT);
        verify(attempts).control(8L, MentorRequest.Kind.REVIEW, MentorReviewPass.EVENTS_PER_ACCOUNT);
    }
}
