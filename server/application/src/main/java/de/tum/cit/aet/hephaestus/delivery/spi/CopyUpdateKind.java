package de.tum.cit.aet.hephaestus.delivery.spi;

public enum CopyUpdateKind {
    EDITED,
    GONE,
    /** Another account than the current one wrote the copy, so it was not changed. */
    WRITTEN_BY_ANOTHER_ACCOUNT,
    TRANSIENT,
    UNSUPPORTED
}
