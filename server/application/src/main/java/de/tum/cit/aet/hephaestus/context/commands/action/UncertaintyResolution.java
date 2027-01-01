package de.tum.cit.aet.hephaestus.context.commands.action;

/** What lets a target lane move past an uncertain write: proof, or that its owner was deleted. */
public enum UncertaintyResolution {
    FOUND,
    ABSENT,
    REFUSED,
    RECONCILED,
    /** The owner of the write was deleted, so no later check can prove it. */
    ERASED
}
