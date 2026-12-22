package de.tum.cit.aet.hephaestus.delivery.egress;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.provider.SilentModeQuery;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import java.util.function.BooleanSupplier;

/** The real guard over answers that a test controls. */
public final class EgressGuards {

    private EgressGuards() {}

    public static OutboundEgressGuard behind(RestoreBarrier barrier) {
        return new InstanceEgressGuard(() -> false, barrier);
    }

    public static OutboundEgressGuard open() {
        return of(() -> false, () -> false);
    }

    /** A supplier that throws stands for an answer that cannot be read. */
    public static OutboundEgressGuard of(SilentModeQuery silentMode, BooleanSupplier restoreBarrierUp) {
        // A default answer, not a stub: silent mode can refuse the write before the guard asks the barrier.
        RestoreBarrier barrier = mock(
                RestoreBarrier.class,
                call -> call.getMethod().getName().equals("isUp")
                        ? restoreBarrierUp.getAsBoolean()
                        : RETURNS_DEFAULTS.answer(call));
        return new InstanceEgressGuard(silentMode, barrier);
    }
}
