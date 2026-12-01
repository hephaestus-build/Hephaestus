package de.tum.cit.aet.hephaestus.integration.core.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class OutboundEgressGuardTest extends BaseUnitTest {

    @Test
    void shouldAllowDeliveryWhenStoredStateIsExplicitlyReleased() {
        OutboundEgressGuard guard = new OutboundEgressGuard(() -> false, () -> false);

        assertThatCode(() -> guard.requireDeliveryAllowed("test")).doesNotThrowAnyException();
    }

    @Test
    void shouldBlockDeliveryWhenSilentModeIsEngaged() {
        OutboundEgressGuard guard = new OutboundEgressGuard(() -> true, () -> false);

        assertThatThrownBy(() -> guard.requireDeliveryAllowed("test"))
                .isInstanceOf(OutboundEgressSuppressedException.class);
    }

    @Test
    void shouldFailClosedWhenStateCannotBeRead() {
        OutboundEgressGuard guard = new OutboundEgressGuard(
                () -> {
                    throw new IllegalStateException("database unavailable");
                },
                () -> false);

        assertThatThrownBy(() -> guard.requireDeliveryAllowed("test"))
                .isInstanceOf(OutboundEgressSuppressedException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseDeliveryWhenTheRestoreBarrierIsUp() {
        OutboundEgressGuard guard = new OutboundEgressGuard(() -> false, () -> true);

        assertThatThrownBy(() -> guard.requireDeliveryAllowed("test"))
                .isInstanceOf(OutboundEgressSuppressedException.class);
        assertThat(guard.deliveryAllowed("test")).isFalse();
    }

    @Test
    void shouldAllowMaintenanceWhenOnlyTheRestoreBarrierIsUp() {
        assertThat(new OutboundEgressGuard(() -> false, () -> true).maintenanceAllowed("gitlab.rotate-token"))
                .isTrue();
        assertThat(new OutboundEgressGuard(() -> true, () -> false).maintenanceAllowed("gitlab.rotate-token"))
                .isFalse();
    }

    @Test
    void shouldFailClosedWhenTheBarrierCannotBeRead() {
        OutboundEgressGuard guard = new OutboundEgressGuard(() -> false, () -> {
            throw new IllegalStateException("database unavailable");
        });

        assertThat(guard.deliveryAllowed("test")).isFalse();
    }
}
