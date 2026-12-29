package de.tum.cit.aet.hephaestus.work.activity.spi;

/** Repairs reconstructible activity after provider data has committed. */
public interface ActivityLedgerRepair {
    int reconcileRepository(long workspaceId, long repositoryId);
}
