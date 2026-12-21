package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** When an answer outside a workspace may still be stored. The locks and the deletes are the integration test's. */
class PersonalAnswerBasisTest extends BaseUnitTest {
    private static final long ACCOUNT = 7;
    private static final UUID ATTEMPT = UUID.randomUUID();
    private static final UUID QUESTION = UUID.randomUUID();
    private static final UUID GOAL = UUID.randomUUID();

    private final MentorAttemptBasisEdgeRepository edges = mock(MentorAttemptBasisEdgeRepository.class);
    private final MentorAppQuestionRepository questions = mock(MentorAppQuestionRepository.class);
    private final KeptGoals goals = mock(KeptGoals.class);
    private final PersonalAnswerBasis basis = new PersonalAnswerBasis(edges, questions, goals);

    @BeforeEach
    void setUp() {
        when(questions.existing(ACCOUNT, Set.of(QUESTION))).thenReturn(1L);
        when(goals.lockCurrentGoal(ACCOUNT)).thenReturn(GOAL);
    }

    @Test
    void shouldStandWhileTheGoalAndEveryMessageStand() {
        read(edge(BasisKind.MESSAGE, QUESTION), edge(BasisKind.GOAL, GOAL));

        assertThat(current(Transport.APP, ATTEMPT)).isTrue();
    }

    @Test
    void shouldEndOnceAMessageIsDeleted() {
        read(edge(BasisKind.MESSAGE, QUESTION));
        when(questions.existing(ACCOUNT, Set.of(QUESTION))).thenReturn(0L);

        assertThat(current(Transport.APP, ATTEMPT)).isFalse();
    }

    @Test
    void shouldEndOnceTheGoalIsForgottenOrReplaced() {
        read(edge(BasisKind.MESSAGE, QUESTION), edge(BasisKind.GOAL, GOAL));

        when(goals.lockCurrentGoal(ACCOUNT)).thenReturn(null);
        assertThat(current(Transport.APP, ATTEMPT)).as("forgotten").isFalse();

        when(goals.lockCurrentGoal(ACCOUNT)).thenReturn(UUID.randomUUID());
        assertThat(current(Transport.APP, ATTEMPT)).as("replaced").isFalse();
    }

    @Test
    void shouldDenyWhatItCannotProve() {
        read();
        assertThat(current(Transport.APP, ATTEMPT)).as("nothing recorded").isFalse();

        read(edge(BasisKind.MESSAGE, QUESTION), edge(otherKind(), UUID.randomUUID()));
        assertThat(current(Transport.APP, ATTEMPT))
                .as("a source it cannot check")
                .isFalse();

        read(edge(BasisKind.MESSAGE, QUESTION));
        assertThat(current(Transport.APP, UUID.randomUUID()))
                .as("another attempt's basis")
                .isFalse();
        assertThat(current(Transport.SLACK, ATTEMPT)).as("a Slack answer").isFalse();
    }

    private static BasisKind otherKind() {
        return Set.of(BasisKind.values()).stream()
                .filter(kind -> kind != BasisKind.MESSAGE && kind != BasisKind.GOAL)
                .findAny()
                .orElseThrow();
    }

    private void read(MentorAttemptBasisEdgeRepository.Edge... recorded) {
        when(edges.personalEdges(anyLong(), any())).thenReturn(List.of(recorded));
    }

    private static MentorAttemptBasisEdgeRepository.Edge edge(BasisKind kind, UUID id) {
        return new Recorded(ATTEMPT, kind.name(), id.toString());
    }

    private record Recorded(UUID getAttempt, String getKind, String getRefId)
            implements MentorAttemptBasisEdgeRepository.Edge {}

    private boolean current(Transport transport, UUID proven) {
        var audience = new Audience(transport, null, "place", null);
        var scope = new ScopeStamp(ACCOUNT, 1, 0, 0, new AuthorityScope.Personal());
        return basis.isCurrentForAttempt(new BasisRef(proven), audience, scope, ATTEMPT, 1);
    }
}
