package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * A store that a repair outside an erasure request can erase from. It erases the selected rows that still match the
 * person when the statement runs, so a row that moved to another person after its selection stays (#6188). It is
 * sealed: only the final plain store implements it, so a store that changes what an erasure removes cannot pass the
 * sweep's check.
 */
public sealed interface StillMatchingErasure permits StillMatchingJdbcPersonDataStore {
    long eraseStillMatching(PersonDataSelection selection, PersonScope scope);

    /**
     * Whether the store's step runs again on a later pass of the request, also after its receipt. Its receipt keeps the
     * first count. Only a store whose erasure is an idempotent redaction says so. Each pass, the first one too, erases
     * with {@link #eraseStillMatching}: a row that a write restored after the step ran is redacted again, and a row
     * that names another person by now stays (#6208).
     */
    boolean reapplyOnRetry();
}
