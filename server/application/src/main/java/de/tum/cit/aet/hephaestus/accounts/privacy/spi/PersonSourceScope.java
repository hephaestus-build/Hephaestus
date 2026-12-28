package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

public enum PersonSourceScope {
    CONVERSATIONS,
    DOCUMENTS,
    SCM_SOURCES,
    /**
     * The work that a member captured, by {@code captured_work.id}. A person's scope selects none of it: the store of
     * that work finds it by the account.
     */
    CAPTURED_WORK
}
