package de.tum.cit.aet.hephaestus.delivery.action;

/** The proof that lets a target lane move past an uncertain write. */
public enum UncertaintyResolution {
    FOUND,
    ABSENT,
    REFUSED,
    RECONCILED
}
