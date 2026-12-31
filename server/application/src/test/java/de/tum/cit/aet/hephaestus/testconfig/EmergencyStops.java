package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The emergency stop with a fixed answer. */
public record EmergencyStops(boolean isOn, @Nullable Instant lastOn) implements EmergencyStop {
    public static EmergencyStop off() {
        return new EmergencyStops(false, null);
    }

    public static EmergencyStop on() {
        return new EmergencyStops(true, Instant.now());
    }

    @Override
    public boolean holdOff() {
        return !isOn;
    }
}
