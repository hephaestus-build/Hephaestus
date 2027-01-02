package de.tum.cit.aet.hephaestus.context.commands.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class OutboundEgressGuardTest extends BaseUnitTest {

    @Test
    void shouldAllowDeliveryWhenTheHoldIsDown() {
        OutboundEgressGuard guard = EgressGuards.open();

        assertThatCode(() -> guard.requireDeliveryAllowed("test")).doesNotThrowAnyException();
        assertThat(guard.deliveryAllowed("test")).isTrue();
    }

    @Test
    void shouldRefuseDeliveryWhenTheRestoreBarrierIsUp() {
        assertRefused(EgressGuards.of(() -> true));
    }

    @Test
    void shouldRefuseDeliveryWhenTheRestoreBarrierCannotBeRead() {
        assertRefusedAsUnreadable(EgressGuards.of(OutboundEgressGuardTest::unreadable));
    }

    @Test
    void shouldReadTheHoldAgainForEveryWrite() {
        var barrierUp = new AtomicBoolean();
        OutboundEgressGuard guard = EgressGuards.of(barrierUp::get);
        assertThat(guard.deliveryAllowed("test")).isTrue();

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
