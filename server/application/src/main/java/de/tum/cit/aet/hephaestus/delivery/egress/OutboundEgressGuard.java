package de.tum.cit.aet.hephaestus.delivery.egress;

import de.tum.cit.aet.hephaestus.connections.egress.RestoreBarrierQuery;
import de.tum.cit.aet.hephaestus.connections.egress.SilentModeQuery;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

/**
 * Final, fail-closed check immediately before an external delivery-write attempt. Silent Mode and the restore barrier
 * each refuse it; a read, such as a readback or a restore check, never asks.
 */
@Component
@Slf4j
@NamedInterface(name = "api", propagate = false)
public class OutboundEgressGuard {

    private final SilentModeQuery silentModeQuery;
    private final RestoreBarrierQuery restoreBarrier;

    public OutboundEgressGuard(SilentModeQuery silentModeQuery, RestoreBarrierQuery restoreBarrier) {
        this.silentModeQuery = silentModeQuery;
        this.restoreBarrier = restoreBarrier;
    }

    public void requireDeliveryAllowed(String operation) {
        Decision decision = decide(operation, true);
        if (!decision.allowed()) {
            if (decision.cause() != null) {
                throw new OutboundEgressSuppressedException(operation, decision.cause());
            }
            throw new OutboundEgressSuppressedException(operation);
        }
    }

    public boolean deliveryAllowed(String operation) {
        return decide(operation, true).allowed();
    }

    /**
     * Whether a provider write that keeps a connection working, and repeats no effect, may run: Silent Mode refuses it,
     * and the restore barrier does not. A long check after a restore must not let a credential expire.
     */
    public boolean maintenanceAllowed(String operation) {
        return decide(operation, false).allowed();
    }

    private Decision decide(String operation, boolean delivery) {
        final boolean engaged;
        try {
            engaged = silentModeQuery.isSilentModeEngaged() || (delivery && restoreBarrier.isUp());
        } catch (RuntimeException e) {
            log.error(
                    "Outbound operation blocked: Silent Mode or restore barrier unavailable, operation={}",
                    operation,
                    e);
            return new Decision(false, e);
        }
        if (engaged) {
            log.debug("Outbound operation suppressed: operation={}", operation);
            return new Decision(false, null);
        }
        return new Decision(true, null);
    }

    private record Decision(boolean allowed, @Nullable RuntimeException cause) {}
}
