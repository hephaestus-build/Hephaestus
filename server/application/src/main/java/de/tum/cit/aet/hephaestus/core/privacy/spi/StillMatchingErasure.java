package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * A store that a repair outside an erasure request can erase from. It erases the selected rows that still match the
 * person when the statement runs, so a row that moved to another person after its selection stays (#6188).
 */
public interface StillMatchingErasure {
    long eraseStillMatching(PersonDataSelection selection, PersonScope scope);
}
