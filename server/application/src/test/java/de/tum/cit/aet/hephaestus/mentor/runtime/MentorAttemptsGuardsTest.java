package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Which outcomes the commit's basis check can stop (RV3 § 2.2, T7). An outcome that rests on what the call read ends
 * {@code BASIS_CHANGED} when that changed. An outcome that reports why there is no answer is never checked, so a
 * refusal, a withheld ending or the fixed line can always end the attempt.
 */
@Tag("unit")
class MentorAttemptsGuardsTest {
    private final MentorRequestKindRules rules = mock(MentorRequestKindRules.class);
    private final MentorRequest request = mock(MentorRequest.class);
    private final MentorAttempt attempt = mock(MentorAttempt.class);

    /** The outcomes that rest on what the call read. */
    static Stream<Outcome> read() {
        var post = new TeamPost(
                1L,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("The route has no fallback.", null, List.of()),
                List.of(new TeamPost.Source(
                        0, TeamMessageSourceKind.RESULT, UUID.randomUUID(), "1", Instant.EPOCH, true, null)));
        return Stream.of(
                new Outcome.Answered(null, "Use a guard clause."),
                new Outcome.Reviewed(new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.NOTHING_TO_SAY)),
                new Outcome.Reviewed(new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.ANSWER_INVALID)),
                new Outcome.TeamReviewed(
                        new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.WRITTEN), post, List.of()));
    }

    @ParameterizedTest
    @MethodSource("read")
    void shouldEndAnOutcomeThatRestsOnAChangedBasisAsBasisChanged(Outcome outcome) {
        when(rules.authorityRefusal(request, attempt)).thenReturn(Optional.empty());
        when(rules.basisCurrent(request, attempt, outcome)).thenReturn(false);

        assertThat(MentorAttempts.guards(rules, request, attempt, outcome))
                .isEqualTo(MentorAttempts.End.failed(MentorRequest.EndReason.BASIS_CHANGED));
    }

    @ParameterizedTest
    @MethodSource("read")
    void shouldLetAnOutcomeThatRestsOnACurrentBasisEndAsItSays(Outcome outcome) {
        when(rules.authorityRefusal(request, attempt)).thenReturn(Optional.empty());
        when(rules.basisCurrent(request, attempt, outcome)).thenReturn(true);

        assertThat(MentorAttempts.guards(rules, request, attempt, outcome)).isNull();
    }

    /** A refusal is how a withheld ending reaches the commit; it never reads the basis it may report. */
    @ParameterizedTest
    @EnumSource(Refusal.class)
    void shouldNeverCheckTheBasisOfARefusal(Refusal refusal) {
        when(rules.authorityRefusal(request, attempt)).thenReturn(Optional.empty());

        assertThat(MentorAttempts.guards(rules, request, attempt, new Outcome.Failed(refusal)))
                .isNull();
        verify(rules, never()).basisCurrent(any(), any(), any());
    }

    /** The fixed pointer to the app has no basis. */
    @ParameterizedTest
    @MethodSource("continued")
    void shouldNeverCheckTheBasisOfTheFixedLine(Outcome outcome) {
        when(rules.authorityRefusal(request, attempt)).thenReturn(Optional.empty());

        assertThat(MentorAttempts.guards(rules, request, attempt, outcome)).isNull();
        verify(rules, never()).basisCurrent(any(), any(), any());
    }

    static Stream<Outcome> continued() {
        return Stream.of(new Outcome.Continued());
    }

    /** The owner's authority comes first: a refused authority ends the attempt before any basis is read. */
    @ParameterizedTest
    @MethodSource("read")
    void shouldEndOnTheAuthorityBeforeTheBasis(Outcome outcome) {
        when(rules.authorityRefusal(request, attempt))
                .thenReturn(Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED));

        assertThat(MentorAttempts.guards(rules, request, attempt, outcome))
                .isEqualTo(MentorAttempts.End.failed(MentorRequest.EndReason.AUTHORIZATION_CHANGED));
        verify(rules, never()).basisCurrent(any(), any(), any());
    }
}
