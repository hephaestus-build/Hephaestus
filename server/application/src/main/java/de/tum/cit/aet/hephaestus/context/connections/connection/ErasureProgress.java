package de.tum.cit.aet.hephaestus.context.connections.connection;

import org.springframework.modulith.NamedInterface;

/** What remains after one call to {@link ConnectionDataErasure#erase}. */
@NamedInterface(name = "connection", propagate = false)
public enum ErasureProgress {
    /** The owner erased part of its data. It needs another call. */
    MORE,
    /** No data that this owner must erase remains. */
    DONE
}
