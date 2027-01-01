package de.tum.cit.aet.hephaestus.context.sync;

import org.springframework.modulith.NamedInterface;

/** Holds the active workspace, connection and run in the transaction of a write that has no read grant. */
@NamedInterface(name = "sync", propagate = false)
public interface SyncRunWriteCheck {

    void checkWithConnection();
}
