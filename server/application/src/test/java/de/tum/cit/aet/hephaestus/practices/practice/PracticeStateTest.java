package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class PracticeStateTest extends BaseUnitTest {

    @Test
    void shouldPutADraftInUseAndNeverMakeAPracticeInUseADraftAgain() {
        assertThat(PracticeState.DRAFT.canTransitionTo(PracticeState.ACTIVE)).isTrue();
        assertThat(PracticeState.ACTIVE.canTransitionTo(PracticeState.DRAFT)).isFalse();
        assertThat(PracticeState.ACTIVE.canTransitionTo(PracticeState.ACTIVE)).isFalse();
        assertThat(PracticeState.DRAFT.canTransitionTo(PracticeState.DRAFT)).isFalse();
        assertThat(PracticeState.STOPPED.canTransitionTo(PracticeState.DRAFT)).isFalse();
    }

    @Test
    void shouldStopOnlyAnActivePracticeAndResumeOnlyAStoppedOne() {
        assertThat(PracticeState.ACTIVE.canTransitionTo(PracticeState.STOPPED)).isTrue();
        assertThat(PracticeState.STOPPED.canTransitionTo(PracticeState.ACTIVE)).isTrue();
        assertThat(PracticeState.DRAFT.canTransitionTo(PracticeState.STOPPED)).isFalse();
        assertThat(PracticeState.STOPPED.canTransitionTo(PracticeState.STOPPED)).isFalse();
    }

    @Test
    void shouldRememberTheLastStopAfterAResume() {
        var practice = new Practice();
        var stoppedAt = Instant.parse("2026-12-22T10:00:00Z");

        practice.stop(stoppedAt);
        assertThat(practice.isStopped()).isTrue();
        assertThatThrownBy(() -> practice.stop(stoppedAt.plusSeconds(1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(practice::activate).isInstanceOf(IllegalStateException.class);

        practice.resume();
        assertThat(practice.getState()).isEqualTo(PracticeState.ACTIVE);
        assertThat(practice.getStoppedAt()).isEqualTo(stoppedAt);
        assertThatThrownBy(practice::resume).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseToActivateAPracticeThatIsAlreadyInUse() {
        var practice = new Practice();

        assertThatThrownBy(practice::activate).isInstanceOf(IllegalStateException.class);
        assertThat(practice.getState()).isEqualTo(PracticeState.ACTIVE);
    }
}
