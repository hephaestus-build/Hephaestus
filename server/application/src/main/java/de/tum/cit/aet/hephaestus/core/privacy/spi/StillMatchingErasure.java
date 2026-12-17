package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * A store that a repair outside an erasure request can erase from. It erases the selected rows that still match the
 * person when the statement runs, so a row that moved to another person after its selection stays (#6188). It is
 * sealed: only the final plain store implements it, so a store that changes what an erasure removes cannot pass the
 * sweep's check.
 */
public sealed interface StillMatchingErasure permits StillMatchingJdbcPersonDataStore {
    long eraseStillMatching(PersonDataSelection selection, PersonScope scope);
}
