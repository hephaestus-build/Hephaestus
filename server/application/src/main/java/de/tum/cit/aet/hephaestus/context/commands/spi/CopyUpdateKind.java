package de.tum.cit.aet.hephaestus.context.commands.spi;

public enum CopyUpdateKind {
    EDITED,
    GONE,
    /** Another account than the current one wrote the copy, so it was not changed. */
    WRITTEN_BY_ANOTHER_ACCOUNT,
    /** The provider's limit refused a call before the change, so the copy is as it was and may be changed later. */
    LIMITED,
    TRANSIENT,
    UNSUPPORTED
}
