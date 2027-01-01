package de.tum.cit.aet.hephaestus.work.spi;

public enum PersonSourceScope {
    CONVERSATIONS,
    DOCUMENTS,
    SCM_SOURCES,
    /** The integration declares the native identities on its rows for export and erasure in IntegrationRows. */
    INTEGRATION_ROWS,
    /**
     * The work that a member captured, by {@code captured_work.id}. A person's scope selects none of it: the store of
     * that work finds it by the account.
     */
    CAPTURED_WORK
}
