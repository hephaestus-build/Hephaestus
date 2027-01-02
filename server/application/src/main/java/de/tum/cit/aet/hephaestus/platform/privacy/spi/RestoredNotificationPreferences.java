package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.time.Instant;

/** Reapply a recorded choice without producing another journal entry. */
public interface RestoredNotificationPreferences {
    void restoreConnectionAlerts(long accountId, boolean enabled, Instant decidedAt);
}
