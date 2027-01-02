package de.tum.cit.aet.hephaestus.context.commands.egress;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.action.RestoreBarrier;
import java.util.function.BooleanSupplier;

/** The real guard over answers that a test controls. */
public final class EgressGuards {

    private EgressGuards() {}

    public static OutboundEgressGuard behind(RestoreBarrier barrier) {
        return new InstanceEgressGuard(barrier);
    }

    public static OutboundEgressGuard open() {
        return of(() -> false);
    }

    /** A supplier that throws stands for an answer that cannot be read. */
    public static OutboundEgressGuard of(BooleanSupplier restoreBarrierUp) {
        RestoreBarrier barrier = mock(
                RestoreBarrier.class,
                call -> call.getMethod().getName().equals("isUp")
                        ? restoreBarrierUp.getAsBoolean()
                        : RETURNS_DEFAULTS.answer(call));
        return new InstanceEgressGuard(barrier);
    }
}
