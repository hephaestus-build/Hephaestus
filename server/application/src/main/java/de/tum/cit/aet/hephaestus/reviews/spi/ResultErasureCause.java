package de.tum.cit.aet.hephaestus.reviews.spi;

/** Why results go. The mentor decides per cause whether the answers that showed their feedback are redacted. */
public enum ResultErasureCause {
    /**
     * Their source was withdrawn: a disconnect, an uninstall, a channel erasure, or any end of a submitted team version,
     * its expiry included.
     */
    WITHDRAWAL,
    /** They reached the end of their retention. An answer keeps its own retention, so it is not redacted. */
    RETENTION
}
