package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.time.Instant;
import java.util.UUID;

/** Reapplies a developer's withdrawal to the exact flag a restore might make active again. */
public interface RestoredFeedbackFlags {
    void withdrawAgain(long workspaceId, UUID flagId, Instant at);
}
