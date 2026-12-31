package de.tum.cit.aet.hephaestus.platform.egress;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Read port for the emergency stop of the instance. While it is on, no review starts, no model is called and nothing is
 * sent. {@link SilentModeQuery Silent mode} is another switch: it holds back only what goes out, and reviews go on. Each
 * read asks the database, as a cache would let work go on just after a stop.
 */
public interface EmergencyStop {
    boolean isOn();

    /**
     * Whether work may start in the running transaction. A stop waits until that transaction ends, so it finds the work
     * that starts here.
     */
    boolean holdOff();

    /** When an admin stopped the instance last, also after the release. Work that started before this time ends. */
    @Nullable
    Instant lastOn();
}
