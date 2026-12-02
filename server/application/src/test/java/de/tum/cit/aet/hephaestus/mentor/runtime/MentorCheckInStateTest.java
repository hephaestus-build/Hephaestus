package de.tum.cit.aet.hephaestus.mentor.runtime;

import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn.State.ACTIVE;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn.State.PAUSED;
import static de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn.State.STOPPED;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn.State;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class MentorCheckInStateTest extends BaseUnitTest {
    @Test
    void shouldPauseAndResumeEachOtherAndStopFromEitherState() {
        assertThat(ACTIVE.canTransitionTo(PAUSED)).isTrue();
        assertThat(PAUSED.canTransitionTo(ACTIVE)).isTrue();
        assertThat(ACTIVE.canTransitionTo(STOPPED)).isTrue();
        assertThat(PAUSED.canTransitionTo(STOPPED)).isTrue();
    }

    @Test
    void shouldAllowNoTransitionFromAStoppedCheckInOrToTheSameState() {
        assertThat(Arrays.stream(State.values()).filter(STOPPED::canTransitionTo))
                .isEmpty();
        assertThat(Arrays.stream(State.values()).filter(state -> state.canTransitionTo(state)))
                .isEmpty();
    }
}
