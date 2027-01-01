package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** Drains retired objects even during recovery, when the scheduled expiry job is disabled. */
public interface PurgedWorkspaceObjects {
    boolean removeRetired();
}
