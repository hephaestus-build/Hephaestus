package de.tum.cit.aet.hephaestus.actions.egress;

import de.tum.cit.aet.hephaestus.actions.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStopQuery;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads each stop of the instance again for each write. */
@Component
@RequiredArgsConstructor
@Slf4j
class InstanceEgressGuard implements OutboundEgressGuard {

    private final SilentModeQuery silentModeQuery;
    private final EmergencyStopQuery emergencyStop;
    private final RestoreBarrier restoreBarrier;

    @Override
    public void requireDeliveryAllowed(String operation) {
        Decision decision = decide(operation);
        if (!decision.allowed()) {
            if (decision.cause() != null) {
                throw new OutboundEgressSuppressedException(operation, decision.cause());
            }
            throw new OutboundEgressSuppressedException(operation);
        }
    }

    @Override
    public boolean deliveryAllowed(String operation) {
        return decide(operation).allowed();
    }

    private Decision decide(String operation) {
        final boolean engaged;
        try {
            engaged = silentModeQuery.isSilentModeEngaged() || emergencyStop.isStopped() || restoreBarrier.isUp();
        } catch (RuntimeException e) {
            log.error(
                    "Outbound operation blocked: Silent Mode, emergency stop or restore barrier unavailable, operation={}",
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
