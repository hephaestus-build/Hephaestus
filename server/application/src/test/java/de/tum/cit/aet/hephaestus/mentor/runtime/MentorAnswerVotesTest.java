package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.spi.AnswerVote;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.VoteOutcome;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * An app vote while a writer holds an authority guard. The database cases are in
 * {@link MentorAnswerVotesIntegrationTest} and {@link MentorAnswerVotesSlackIntegrationTest}.
 */
@Tag("unit")
class MentorAnswerVotesTest {
    private static final long ACCOUNT = 11;
    private static final long WORKSPACE = 21;
    private static final UUID ANSWER = UUID.randomUUID();

    private final MentorAnswerVoteRepository repository = mock(MentorAnswerVoteRepository.class);
    private final MentorAuthorization authorization = mock(MentorAuthorization.class);
    private final PersonDataWriteFence fence = mock(PersonDataWriteFence.class);
    private final MentorAnswerVotes votes =
            new MentorAnswerVotes(repository, authorization, fence, mock(OwnerScope.class));

    @Test
    void shouldAnswerBusyAndWriteNothingWhileAWriterHoldsAnAppAuthorityGuard() {
        when(fence.holdForAccountWrite(ACCOUNT)).thenReturn(true);
        when(repository.placeOf(ACCOUNT, ANSWER)).thenReturn(Optional.of(UUID.randomUUID()));
        when(authorization.captureApp(anyLong(), any(), any())).thenReturn(new MentorAuthorization.Capture.Busy());

        assertThat(votes.setFromApp(ANSWER, ACCOUNT, WORKSPACE, AnswerVote.HELPFUL))
                .isEqualTo(new VoteOutcome.Busy());
        assertThat(votes.clearFromApp(ANSWER, ACCOUNT, WORKSPACE)).isEqualTo(new VoteOutcome.Busy());
        verify(repository, never()).lockTarget(anyLong(), any());
        verify(repository, never()).set(anyLong(), any(), anyString());
        verify(repository, never()).clear(anyLong(), any());
    }
}
