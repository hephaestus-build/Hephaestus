package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval.State;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractOutcome.Code;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** How the erasure reads a retract's outcome: removed, still running, or listed for the administrator. */
@Tag("unit")
class MentorEffectErasureStateTest {
    @Test
    void shouldReadARemovedOrGonePostAsRemoved() {
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.DELIVERED, null)))
                .isEqualTo(State.DELETED);
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.ABSENT, null)))
                .isEqualTo(State.ALREADY_GONE);
    }

    @Test
    void shouldReadAnOpenRetractAsPending() {
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.PENDING, null)))
                .isEqualTo(State.PENDING);
    }

    @Test
    void shouldReadAFailedRemovalAsNotRemovedWithItsReason() {
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.UNCONFIRMED, null)))
                .isEqualTo(State.NOT_CONFIRMED_GONE);
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.REFUSED, "CANT_DELETE_MESSAGE")))
                .isEqualTo(State.NOT_DELETABLE);
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.REFUSED, "NO_CONNECTION")))
                .isEqualTo(State.NOT_CONFIGURED);
        assertThat(MentorEffectErasure.state(new RetractOutcome(Code.REFUSED, "CREDENTIAL_UNREADABLE")))
                .isEqualTo(State.NOT_CONFIGURED);
    }
}
