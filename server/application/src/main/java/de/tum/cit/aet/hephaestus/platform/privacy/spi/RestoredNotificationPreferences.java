package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** Reapply a recorded opt-out without producing another journal entry. */
public interface RestoredNotificationPreferences {
    void disableConnectionAlertsAgain(long accountId);
}
