package de.tum.cit.aet.hephaestus.work.sync;

/** Holds the active workspace, connection and run in the transaction of a write that has no read grant. */
public interface SyncRunWriteCheck {

    void checkWithConnection();
}
