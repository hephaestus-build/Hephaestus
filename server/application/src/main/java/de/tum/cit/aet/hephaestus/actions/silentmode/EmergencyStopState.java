package de.tum.cit.aet.hephaestus.actions.silentmode;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The emergency stop as stored, in the row of silent mode.
 *
 * @param stoppedAt when an admin stopped the instance last; null if nobody ever did
 * @param releasedAt when an admin ended that stop; null while it is on
 */
record EmergencyStopState(
        @Nullable Instant stoppedAt,
        @Nullable Instant releasedAt,
        @Nullable UUID revision) {
    static final EmergencyStopState NEVER = new EmergencyStopState(null, null, null);

    boolean stopped() {
        return stoppedAt != null && releasedAt == null;
    }

    String tag() {
        return revision == null ? "none" : revision.toString();
    }
}
