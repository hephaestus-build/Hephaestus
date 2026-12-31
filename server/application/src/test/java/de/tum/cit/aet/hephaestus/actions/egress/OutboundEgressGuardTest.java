package de.tum.cit.aet.hephaestus.actions.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class OutboundEgressGuardTest extends BaseUnitTest {

    @Test
    void shouldAllowDeliveryWhenSilentModeAndTheBarrierAreOff() {
        OutboundEgressGuard guard = EgressGuards.open();

        assertThatCode(() -> guard.requireDeliveryAllowed("test")).doesNotThrowAnyException();
        assertThat(guard.deliveryAllowed("test")).isTrue();
    }

    @Test
    void shouldRefuseDeliveryWhenSilentModeIsEngaged() {
        assertRefused(EgressGuards.of(() -> true, () -> false));
    }

    @Test
    void shouldRefuseDeliveryWhenTheRestoreBarrierIsUp() {
        assertRefused(EgressGuards.of(() -> false, () -> true));
    }

    @Test
    void shouldRefuseDeliveryOnlyWhileTheEmergencyStopIsOn() {
        var stop = new EmergencyStops();
        var guard = EgressGuards.of(stop);

        stop.stop();
        assertRefused(guard);
        stop.release();
        assertThat(guard.deliveryAllowed("test")).isTrue();
    }

    @Test
    void shouldRefuseDeliveryWhenSilentModeCannotBeRead() {
        assertRefusedAsUnreadable(EgressGuards.of(OutboundEgressGuardTest::unreadable, () -> false));
    }

    @Test
    void shouldRefuseDeliveryWhenTheRestoreBarrierCannotBeRead() {
        assertRefusedAsUnreadable(EgressGuards.of(() -> false, OutboundEgressGuardTest::unreadable));
    }

    @Test
    void shouldReadBothAnswersAgainForEveryWrite() {
        var silent = new AtomicBoolean();
        var barrierUp = new AtomicBoolean();
        OutboundEgressGuard guard = EgressGuards.of(silent::get, barrierUp::get);
        assertThat(guard.deliveryAllowed("test")).isTrue();

        silent.set(true);
        assertRefused(guard);
        silent.set(false);
        barrierUp.set(true);
        assertRefused(guard);
        barrierUp.set(false);
        assertThat(guard.deliveryAllowed("test")).isTrue();
    }

    private static void assertRefused(OutboundEgressGuard guard) {
        assertThat(guard.deliveryAllowed("test")).isFalse();
        assertThatThrownBy(() -> guard.requireDeliveryAllowed("test"))
                .isInstanceOf(OutboundEgressSuppressedException.class)
                .hasNoCause();
    }

    private static void assertRefusedAsUnreadable(OutboundEgressGuard guard) {
        assertThat(guard.deliveryAllowed("test")).isFalse();
        assertThatThrownBy(() -> guard.requireDeliveryAllowed("test"))
                .isInstanceOf(OutboundEgressSuppressedException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    private static boolean unreadable() {
        throw new IllegalStateException("database unavailable");
    }
}
