package de.tum.cit.aet.hephaestus.platform.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.ArrayDeque;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

@Tag("unit")
class EvaluationSnapshotTest {
    private static final EvaluationWork.Item TURN = new EvaluationWork.Item("session", "a", "running", null);
    private static final EvaluationWork.Item ACTION = new EvaluationWork.Item("agent_action", "b", "QUEUED", null);

    private static List<EvaluationWork.Item> read(
            List<EvaluationWork.Item> before, List<EvaluationWork.Item> queued, List<EvaluationWork.Item> after) {
        var answers = new ArrayDeque<>(List.of(before, after));
        return new EvaluationSnapshot(
                        List.of(ids -> queued),
                        List.of(ids -> answers.removeFirst()),
                        () -> List.of(7L),
                        mock(PlatformTransactionManager.class))
                .read();
    }

    @Test
    void shouldSeeWorkThatMovesDuringTheRead() {
        // The turn ends after the snapshot began, so the snapshot does not show what the turn left behind.
        assertThat(read(List.of(TURN), List.of(), List.of())).containsExactly(TURN);
        // The queued work ends before the snapshot began, and wakes the session.
        assertThat(read(List.of(), List.of(), List.of(TURN))).containsExactly(TURN);
    }

    @Test
    void shouldNameTheSameWorkOnce() {
        assertThat(read(List.of(TURN), List.of(ACTION), List.of(TURN))).containsExactly(TURN, ACTION);
    }
}
